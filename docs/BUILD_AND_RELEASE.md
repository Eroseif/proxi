# PROXI: build and release instructions

## 1. Debug APK (every push)
1. Push the project to the `main` branch of your GitHub repo.
2. Open the **Actions** tab, then the latest **Build PROXI APK** run.
3. When it shows a green tick, download the artifact **PROXI-debug-apk** (a zip with the `.apk` inside).
4. Copy the `.apk` to a phone and open it (allow "install from unknown sources" once).

Local build: open the folder in Android Studio (JDK 17) and press Run, or run `gradle assembleDebug` with Gradle 8.10 or newer.

## 2. Signed release APK
A release APK must be signed with your own key. **Keep this key safe: if you lose it you can never update an installed copy of the app, and anyone who gets it can publish fake updates.**

### Create the key (once)
On a computer with Java installed:

    keytool -genkeypair -v -keystore proxi-release.jks -alias proxi -keyalg RSA -keysize 4096 -validity 10000

Choose strong passwords and write them down somewhere safe. Back up `proxi-release.jks` in at least two places. Never put it in the GitHub repo (it is listed in `.gitignore`).

### Turn the key into a text secret
- Windows PowerShell: `[Convert]::ToBase64String([IO.File]::ReadAllBytes("proxi-release.jks")) | Set-Clipboard`
- Mac or Linux: `base64 -w0 proxi-release.jks` (on Mac: `base64 -i proxi-release.jks`)

### Add four secrets to GitHub
Repo -> **Settings** -> **Secrets and variables** -> **Actions** -> **New repository secret**:

| Secret name | Value |
|---|---|
| `PROXI_KEYSTORE_BASE64` | the long text from the step above |
| `PROXI_KEYSTORE_PASSWORD` | the keystore password |
| `PROXI_KEY_ALIAS` | `proxi` (or the alias you chose) |
| `PROXI_KEY_PASSWORD` | the key password |

### Build it
Push any change (or **Actions** -> **Build PROXI APK** -> **Run workflow**). The run now also produces the artifact **PROXI-release-apk**: the signed, shrunk release build.

## 3. Version numbers
Edit `versionCode` (a whole number that must go up with every release) and `versionName` in `app/build.gradle.kts`.

## 4. If the build fails
Open the failed step, search the log for `e: file` and send those lines to whoever maintains the code. Kotlin reports errors in rounds, so fixing one can reveal the next.
