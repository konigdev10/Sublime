# Sublime Android V2.0 — guide pour la compilation (à lire par le cousin)

Projet Android complet (Kotlin + WebView). Il faut le transformer en fichier **APK** installable.
**Important : ce code n'a jamais été compilé** (l'environnement où il a été écrit n'a pas le SDK Android).
Les parties JavaScript sont testées (33 tests automatiques) ; la partie Kotlin a été relue mais pas compilée.
Si la compilation signale une erreur, elle sera probablement petite : copie le message exact et renvoie-le à Samarange.

## Méthode 1 — Android Studio (le plus simple, sur PC)
1. Installer Android Studio (version récente, Koala ou plus).
2. `File > Open` → choisir le dossier **Sublime_Android** (celui qui contient `settings.gradle.kts`).
3. Attendre la fin de « Gradle sync » (téléchargement automatique d'Android SDK 34 si besoin ; accepter les licences).
4. Menu `Build > Build Bundle(s) / APK(s) > Build APK(s)`.
5. L'APK est dans `app/build/outputs/apk/debug/app-debug.apk`.

## Méthode 2 — ligne de commande (JDK 17 + SDK Android 34 installés)
```
./gradlew assembleDebug
```
(Windows : `gradlew.bat assembleDebug`.) Même emplacement pour l'APK.

## Méthode 3 — GitHub Actions (sans rien installer)
Le dossier `.github/workflows/build-apk.yml` est déjà prêt : mettre le contenu du projet dans un dépôt GitHub,
onglet **Actions > Construire l'APK Sublime > Run workflow**, puis télécharger l'artefact **Sublime-APK**.

## Installer l'APK sur le téléphone
- Envoyer `app-debug.apk` au téléphone (WhatsApp, câble, Bluetooth…).
- L'ouvrir ; autoriser « installer des applications inconnues » pour l'application utilisée (Android le propose).
- C'est un APK « debug » : signé automatiquement avec une clé de test. Suffisant pour un usage personnel.

## Points techniques
- applicationId `com.sublime.assistant`, minSdk 24, targetSdk 34, AGP 8.5.2, Kotlin 1.9.24, Gradle 8.9 (wrapper inclus).
- Dépendances : appcompat, core-ktx, webkit (WebViewAssetLoader), documentfile. Rien d'autre.
- **Aucune permission INTERNET** : l'application ne peut pas se connecter. Pas de permission de stockage large.
- L'interface web est dans `app/src/main/assets/web/` (servie par WebViewAssetLoader, jamais depuis Internet).
- Le pont JavaScript → Kotlin est `Bridge.kt` ; TOUTES les règles de sécurité y sont appliquées (permissions, journal, arrêt).
- Tests JS : `node --test tests/actions.test.js` ; `node tests/e2e-android.js` (nécessite Playwright).
