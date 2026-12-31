# CodeForge AI — Native Kotlin + Jetpack Compose AI Coding Agent

A production-ready Android AI Coding Agent & Cloud APK Builder built with **Native Kotlin**, **Jetpack Compose**, **Material 3**, **Room**, **Retrofit + OkHttp**, **WorkManager**, **EncryptedSharedPreferences**, and **GitHub Actions**.

## Features
- **AI Coding Agent**: Multi-provider (Google Gemini, OpenAI, OpenAI-Compatible), full project context awareness, targeted multi-file generation & editing with explicit user approval before writing files.
- **Multi-Tab Code Editor**: Syntax highlighting (Kotlin, Java, HTML, CSS, JS, JSON, XML, Python), line numbers, undo/redo, search & replace, auto-save, code formatting, and file explorer drawer.
- **Project Management**: Create Android/Web/Python projects, ZIP import & export, local backup & restore.
- **GitHub Integration**: Encrypted token auth, create/list/clone repos, branches, commits, push & pull via GitHub REST API.
- **GitHub Actions APK Builder**: Auto-generates `.github/workflows/android-build.yml`, triggers `./gradlew assembleDebug` and `./gradlew assembleRelease`, monitors builds in the background via WorkManager, downloads & installs APK artifacts directly on Android.
- **AI Error Fixing**: Fetches failed GitHub Actions job logs, diagnoses errors with AI, proposes exact file fixes, and applies only after user approval.

## Cloud Build via GitHub Actions (No PC Required)
1. Upload this project to a GitHub repository.
2. Open the **Actions** tab → **Android APK Build** → **Run workflow** (`debug` or `release`).
3. Download the APK from the **Artifacts** section of the completed run.
4. For signed **Release** builds, add these Repository Secrets in GitHub (`Settings → Secrets and variables → Actions`):
   - `KEYSTORE_BASE64` (Base64-encoded `.jks` file)
   - `KEYSTORE_PASSWORD`
   - `KEY_ALIAS`
   - `KEY_PASSWORD`
