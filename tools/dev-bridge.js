// Remplace MainActivity et PlayerService quand l'interface tourne dans un navigateur de bureau.
(() => {
  const params = new URLSearchParams(location.search);
  const local = window.devLog = { copied: [], shared: [], opened: [], bars: null, backWanted: null };
  const audio = window.devAudio = new Audio();
  audio.muted = params.get("mute") === "1";
  let queue = { index: -1, revision: 0, repeat: "off", shuffle: false, queue: [] };
  let wanted = false;
  let loaded = null;
  let quality = "original";
  let sleep = null;
  let error = null;

  const emit = () => {
    const track = queue.queue[queue.index];
    const status = !track ? "idle" : !wanted ? "paused" : audio.readyState < 3 || audio.paused ? "loading" : "playing";
    window.FunkwhaleApp.player(JSON.stringify({
      ...queue, status, wanted, quality, sleep, error, position: Math.round(audio.currentTime * 1000),
      duration: audio.duration ? Math.round(audio.duration * 1000) : track ? track.duration * 1000 : 0,
    }));
  };
  for (const name of ["playing", "pause", "waiting", "seeked", "loadedmetadata"]) audio.addEventListener(name, emit);
  audio.addEventListener("error", () => { if (loaded) { error = "unplayable"; wanted = false; emit(); } });
  audio.addEventListener("ended", () => player("playerNext", { automatic: true }));

  const bridge = message => fetch("/bridge", { method: "POST", body: JSON.stringify(message) }).then(r => r.json());

  async function player(cmd, args) {
    if (cmd === "playerToggle") {
      wanted = !wanted;
      if (!wanted) audio.pause(); else if (loaded) audio.play(); else await start();
    } else if (cmd === "playerSeek") audio.currentTime = args.position / 1000;
    else if (cmd === "playerQuality") quality = args.mode;
    else if (cmd === "playerSleep") sleep = args.track ? "track" : args.minutes ? args.minutes * 60000 : null;
    else if (cmd === "playerPrevious" && audio.currentTime > 4) audio.currentTime = 0;
    else {
      const { result } = await bridge({ id: 0, cmd, args });
      const { load, ...rest } = result;
      queue = rest;
      if (load) { wanted = true; await start(); }
      else if (cmd === "playerNext" || cmd === "playerStop") { wanted = false; loaded = null; audio.removeAttribute("src"); audio.load(); }
    }
    emit();
  }
  async function start() {
    const track = queue.queue[queue.index];
    if (!track) return;
    error = null;
    loaded = track;
    audio.src = "/sound?u=" + encodeURIComponent(track.listen);
    emit();
    await audio.play().catch(() => {});
  }

  const handlers = {
    share: a => { local.shared.push(a.text); },
    open: a => { local.opened.push(a.url); },
    bars: a => { local.bars = a; },
    backWanted: a => { local.backWanted = a.on; },
    clearCovers: () => {},
    haptic: () => {},
  };
  window.FunkwhaleNative = {
    env: () => JSON.stringify({
      version: "dev", sdk: 35, dark: params.get("dark") === "1", lang: params.get("lang") || navigator.language,
      insetTop: Number(params.get("top") || 0), insetBottom: Number(params.get("bottom") || 0),
    }),
    ready: () => params.get("shortcut") || "",
    post: async message => {
      const { id, cmd, args } = JSON.parse(message);
      let reply;
      if (cmd.startsWith("player")) { await player(cmd, args); reply = { id, ok: true, result: {} }; }
      else if (handlers[cmd]) reply = { id, ok: true, result: handlers[cmd](args) || {} };
      else reply = await bridge({ id, cmd, args });
      if (cmd === "logout") await player("playerStop", {});
      setTimeout(() => window.FunkwhaleApp.reply(JSON.stringify(reply)), 0);
    },
  };
})();
