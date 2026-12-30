# Funkwhale Mobile

Client Android non officiel pour [Funkwhale](https://www.funkwhale.audio), le serveur de musique libre et fédéré. Il fonctionne avec Funkwhale 1.x et 2.x et reconnaît la version tout seul. Android 8 ou plus récent.

Project:
https://dev.funkwhale.audio/funkwhale/funkwhale

## Captures d'écran

| Accueil | Album | Lecteur |
|:---:|:---:|:---:|
| <img src="fastlane/metadata/android/fr-FR/images/phoneScreenshots/1.png" width="240" alt="Accueil : boutons Au hasard et Favoris, albums ajoutés et écoutés récemment, morceau en cours"> | <img src="fastlane/metadata/android/fr-FR/images/phoneScreenshots/2.png" width="240" alt="Album ouvert, avec le morceau en cours signalé dans la liste"> | <img src="fastlane/metadata/android/fr-FR/images/phoneScreenshots/3.png" width="240" alt="Lecteur plein écran, teinté d'après la pochette"> |

| Recherche | Connexion | Thème sombre |
|:---:|:---:|:---:|
| <img src="fastlane/metadata/android/fr-FR/images/phoneScreenshots/4.png" width="240" alt="Résultats d'une recherche : artistes, albums et morceaux"> | <img src="fastlane/metadata/android/fr-FR/images/phoneScreenshots/5.png" width="240" alt="Écran de connexion avec un compte, un jeton ou sans compte"> | <img src="fastlane/metadata/android/fr-FR/images/phoneScreenshots/6.png" width="240" alt="Liste de lecture en thème sombre"> |

Les artistes, les albums et les pochettes affichés sont fictifs.

## Installer

### Avec F-Droid

Funkwhale Mobile a son propre dépôt F-Droid. Une fois ce dépôt ajouté, F-Droid propose l'app et ses mises à jour.

1. Installez [F-Droid](https://f-droid.org) si vous ne l'avez pas.
2. Sur votre téléphone, ouvrez **[neokyx.github.io/funkwhale-mobile](https://neokyx.github.io/funkwhale-mobile/)** et touchez **Ajouter le dépôt à F-Droid**.
3. Confirmez l'ajout dans F-Droid, puis cherchez « Funkwhale Mobile » et installez l'app.

Si le bouton ne fait rien, ajoutez le dépôt à la main : dans F-Droid, ouvrez **Paramètres**, puis **Dépôts**, touchez **+** et collez cette adresse :

```
https://neokyx.github.io/funkwhale-mobile/fdroid/repo?fingerprint=B0141EEC5355BEB9590C545B20796C28CB66D4325BD561FF7F696246D57ABE4B
```

La fin de l'adresse est l'empreinte de la clé du dépôt. Elle permet à F-Droid de vérifier que les fichiers viennent bien d'ici.

### Avec l'APK

Téléchargez l'APK depuis la [dernière version publiée](https://github.com/neokyx/funkwhale-mobile/releases/latest) et ouvrez-le. Android vous demandera d'autoriser l'installation. L'APK est le même que dans le dépôt F-Droid : vous pouvez passer de l'un à l'autre sans réinstaller.

## Ce que fait l'app

- Lecture qui continue écran éteint ou dans une autre app, commandée aussi depuis la notification, l'écran verrouillé et un casque
- File d'attente à modifier, lecture aléatoire, répétition, minuteur d'arrêt, reprise là où l'on s'était arrêté
- Accueil avec les albums ajoutés et écoutés récemment, les listes de lecture et des albums à redécouvrir
- Albums, artistes, listes de lecture et genres, recherche, lecture de tout le serveur au hasard
- Favoris, ajout à une liste de lecture, historique d'écoute (avec un compte)
- Écoute sans compte sur les serveurs qui l'autorisent
- Qualité d'origine, ou MP3 à 128 kbit/s converti par le serveur, toujours ou seulement en données mobiles
- Français et anglais, thème clair et sombre

L'écoute hors ligne, les podcasts, l'envoi de musique et l'administration du serveur ne sont pas inclus.

## Connexion

- **Compte** : l'app demande un jeton d'accès au serveur avec le nom d'utilisateur et le mot de passe, ou reprend celui qu'elle a déjà créé. Le mot de passe n'est pas enregistré.
- **Jeton** : à créer sur le site du serveur, dans les réglages du compte. Le lien de l'app ouvre la page avec les bons droits.
- **Sans compte** : pour la musique publique, si le serveur a désactivé « API Requires authentication ».

Le jeton permet de lire la bibliothèque, les favoris, les listes, le profil et l'historique, et de modifier les favoris, les listes et l'historique. Il ne permet ni de supprimer de la musique, ni de changer le mot de passe. Il est chiffré avec le Keystore d'Android, exclu des sauvegardes et jamais transmis à l'interface web embarquée. Il n'est envoyé qu'au serveur choisi, même s'il redirige ailleurs, par exemple vers un stockage S3.

Se déconnecter l'efface du téléphone, pas du serveur : pour le révoquer, supprimez « Funkwhale Mobile » de la liste des applications dans les réglages de votre compte.

Pour l'auto-hébergement, l'app accepte le HTTP simple (avec un avertissement) et les autorités de certification ajoutées par l'utilisateur dans Android. Pour l'interdire, modifiez `app/src/main/res/xml/network_security.xml`.

## Compiler

### Avec Android Studio ou Gradle

```sh
./gradlew assembleRelease
```

Cette voie n'a pas encore été essayée : le projet a été compilé avec le script ci-dessous.

### Sans le SDK de Google (Debian ou Ubuntu 24.04)

```sh
sudo apt install openjdk-21-jdk-headless aapt apksigner zipalign dalvik-exchange android-framework-res
ANDROID_JAR=/chemin/vers/android.jar tools/build.sh
```

`ANDROID_JAR` est l'API d'Android 16 ; l'en-tête du script dit où la trouver. L'APK arrive dans `build/`.

### Signature

`signing/` contient la clé qui a signé l'APK livré, avec son mot de passe. Gardez-en une copie : Android refuse une mise à jour signée par une autre clé. Ne la publiez pas (`signing/` est dans `.gitignore`).

Pour en créer une autre :

```sh
keytool -genkeypair -storetype PKCS12 -keystore signing/release.keystore -alias funkwhalemobile \
        -keyalg RSA -keysize 3072 -validity 10950
printf 'storeFile=release.keystore\nstorePassword=…\nkeyAlias=funkwhalemobile\n' > signing/keystore.properties
```

La version se change dans `version.properties`.

## Politique de confidentialité

Le texte, en français et en anglais, est dans `app/src/main/assets/js/privacy.js`. L'app l'affiche depuis l'écran de connexion et les réglages. Après une modification, changez la date et régénérez la page web à héberger :

```sh
node tools/make-privacy.mjs   # écrit docs/confidentialite.html
```

Le texte doit suivre le code : toute nouvelle donnée traitée par l'app doit y figurer.

## Publier une version

1. Changer `versionCode` et `versionName` dans `version.properties`.
2. Ajouter les nouveautés dans `fastlane/metadata/android/{en-US,fr-FR}/changelogs/<versionCode>.txt` (500 caractères au plus).
3. Valider, puis poser une étiquette `v<versionName>`, par exemple `v1.0.0`. F-Droid repère les nouvelles versions grâce à elle.

Les textes et les images de la fiche F-Droid sont dans `fastlane/metadata/android`.

## Développer l'interface

`tools/dev.sh` sert l'interface sur http://127.0.0.1:8090, à ouvrir dans un navigateur, avec le vrai code réseau, le vrai cache de pochettes et la vraie file d'attente de l'app. Seul le son passe par le navigateur (`tools/dev-bridge.js`). Il faut un serveur Funkwhale accessible, `openjdk-21-jdk-headless` et `libandroid-json-java`.

## Organisation

| Dossier | Contenu |
|---|---|
| `app/src/main/java` | Partie Android : `FunkwhaleApi` (API), `KeyVault` (jeton chiffré), `PlayerService` (lecture, notification), `PlayQueue` (file d'attente), `CoverCache` (pochettes), `MainActivity` (écran, partage) |
| `app/src/main/assets` | Interface en HTML, CSS et JavaScript, sans framework ni étape de compilation |
| `tools` | Compilation sans Gradle, serveur de développement, génération des icônes |

L'interface tourne dans une WebView qui n'a aucun accès au réseau : les appels passent par `FunkwhaleApi` et les pochettes par `CoverCache`. La musique est jouée par le `MediaPlayer` d'Android, dans un service qui survit à la fermeture de l'écran.

## Funkwhale 1.x et 2.x

L'app a été essayée avec Funkwhale 1.4.0 et 2.0.18. `FunkwhaleApi` cherche l'API qui répond (`/api/v1` ou `/api/v2`), même si la page `nodeinfo` du serveur est en panne. Si le serveur passe de la version 1 à la 2, elle s'adapte sans qu'il faille se reconnecter. `js/model.js` traduit ensuite les réponses des deux versions en objets identiques.

| | 1.x | 2.x |
|---|---|---|
| Adresse de l'API | `/api/v1` | `/api/v2` |
| Artiste d'un morceau | `artist` | `artist_credit`, à plusieurs |
| Liste de lecture | `id` | `uuid` |
| Pages d'albums et d'artistes | numérotées, avec un total | curseur, sans total |
| Droits d'un jeton | groupés (`read`) ou détaillés | détaillés seulement |

## Versions d'Android

L'app s'installe sur Android 8 et plus récent, et vise Android 16 (API 36).

- **Android 13 et plus** : le bouton Retour passe par `OnBackInvokedCallback`, enregistré seulement quand l'interface a quelque chose à fermer (`nav.js`, `watchBack`). La langue de l'app se règle aussi dans les réglages d'Android (`res/xml/locales.xml`). La notification du lecteur n'a pas besoin d'autorisation : Android l'exempte.
- **Android 15 et plus** : l'interface dessine sous les barres système et gère elle-même les marges, l'encoche et le clavier (`applyInsets`).
- **Android 8 à 12** : `onBackPressed` reste utilisé.
- **WebView ancienne** : `js/compat.js` et la fin d'`app.css` couvrent les téléphones qui ne mettent plus à jour leur WebView. L'app a été essayée sous Android 9 avec la version 75, de 2019.

## Style

Les couleurs s'inspirent de l'app web de Funkwhale 2 : beige, gris chauds, bleu profond, orange vif. Les pochettes donnent leur teinte au lecteur et aux en-têtes (`js/tint.js`). Les couleurs `--ground` d'`app.css` sont répétées dans `res/values*/colors.xml` et dans `MainActivity.setBars`.

L'icône est propre à ce projet. Le nom et le logo de Funkwhale appartiennent au projet Funkwhale.

## Licences

Code sous licence MIT. Police Bricolage Grotesque (OFL 1.1), icônes Lucide (ISC) : textes dans `app/src/main/assets/licenses`. Funkwhale est un projet indépendant, sous licence AGPL 3.0.
