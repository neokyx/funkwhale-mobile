package io.github.neokyx.funkwhalemobile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;

/** Garde les pochettes sur le téléphone, les plus anciennes laissant la place aux nouvelles. */
public final class CoverCache {

    private static final long MAX_BYTES = 80L * 1024 * 1024;

    private final File dir;
    private final FunkwhaleApi api;
    private long size = -1;

    public CoverCache(File dir, FunkwhaleApi api) {
        this.dir = dir;
        this.api = api;
    }

    public byte[] get(String address) throws FunkwhaleApi.Failure {
        File file = new File(dir, name(address));
        byte[] kept = load(file);
        if (kept != null) return kept;
        byte[] fresh = api.cover(address);
        store(file, fresh);
        return fresh;
    }

    private static byte[] load(File file) {
        if (!file.isFile()) return null;
        try {
            byte[] bytes = new byte[(int) file.length()];
            InputStream in = new FileInputStream(file);
            try {
                int at = 0;
                int n;
                while (at < bytes.length && (n = in.read(bytes, at, bytes.length - at)) != -1) at += n;
                if (at < bytes.length || at == 0) return null;
            } finally {
                in.close();
            }
            file.setLastModified(System.currentTimeMillis());
            return bytes;
        } catch (IOException e) {
            return null;
        }
    }

    /** Un échec d'écriture (espace plein) est sans gravité : la pochette sera redemandée. */
    private synchronized void store(File file, byte[] bytes) {
        if (!dir.isDirectory() && !dir.mkdirs()) return;
        try {
            File part = File.createTempFile("part", null, dir);
            FileOutputStream out = new FileOutputStream(part);
            try {
                out.write(bytes);
            } finally {
                out.close();
            }
            if (!part.renameTo(file)) part.delete();
        } catch (IOException e) {
            return;
        }
        if (size < 0) size = total();
        else size += bytes.length;
        if (size > MAX_BYTES) trim();
    }

    private long total() {
        long sum = 0;
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) sum += f.length();
        return sum;
    }

    /** Libère un quart de la place, en commençant par ce qui n'a pas servi depuis le plus longtemps. */
    private void trim() {
        File[] files = dir.listFiles();
        if (files == null) return;
        final long[] dates = new long[files.length];
        Integer[] order = new Integer[files.length];
        for (int i = 0; i < files.length; i++) {
            dates[i] = files[i].lastModified();
            order[i] = i;
        }
        Arrays.sort(order, new Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                return Long.compare(dates[a], dates[b]);
            }
        });
        size = total();
        for (Integer i : order) {
            if (size <= MAX_BYTES * 3 / 4) return;
            long length = files[i].length();
            if (files[i].delete()) size -= length;
        }
    }

    public synchronized void clear() {
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) f.delete();
        size = 0;
    }

    private static String name(String address) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(address.getBytes("UTF-8"));
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < 16; i++) out.append(String.format("%02x", hash[i]));
            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
