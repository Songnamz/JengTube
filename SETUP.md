# Setup

## 1. Signing key (one time)

Every APK must be signed with the same key, or Android refuses to update the app. The key was generated on the PC with OpenSSL. It's a PKCS#12 keystore, which Android's build tools accept.

```
C:\Users\admin\Documents\JengTube-signing\
├─ jengtube-release.p12      the keystore (never commit it)
├─ KEYSTORE_BASE64.txt       the same keystore as one base64 line, for GitHub
└─ SECRETS-README.txt        the password and alias
```

**Back this folder up somewhere private**, for example a password manager or an encrypted drive. If you lose it, the next APK can't update the installed app until you uninstall it, which deletes the app's data.

To generate a new key yourself, run this in Git Bash:

```bash
PASS=$(openssl rand -base64 48 | tr -dc 'A-Za-z0-9' | head -c 24); echo "$PASS"
MSYS_NO_PATHCONV=1 openssl req -x509 -newkey rsa:4096 -sha256 -days 36500 -nodes \
  -keyout key.pem -out cert.pem -subj "/CN=JengTube/O=Personal"
openssl pkcs12 -export -inkey key.pem -in cert.pem -name jengtube \
  -out jengtube-release.p12 -passout "pass:$PASS"
rm key.pem cert.pem
base64 -w0 jengtube-release.p12 > KEYSTORE_BASE64.txt
```

If you have a JDK, `keytool -genkeypair -v -keystore jengtube-release.jks -alias jengtube -keyalg RSA -keysize 4096 -validity 36500` works too.

## 2. GitHub Secrets

In the repo, go to **Settings → Secrets and variables → Actions → New repository secret** and add:

| Name | Value |
|---|---|
| `KEYSTORE_BASE64` | the whole contents of `KEYSTORE_BASE64.txt` |
| `KEYSTORE_PASSWORD` | the password from `SECRETS-README.txt` |
| `KEY_ALIAS` | `jengtube` |
| `KEY_PASSWORD` | the same password (PKCS#12 uses one password for both) |

Until these are set, CI still builds but produces an unsigned APK, which can't be installed, and publishes no Release.

Then re-run the workflow (**Actions → Build APK → Run workflow**) or push a commit.

## 3. Google sign-in (subscriptions, likes, playlists)

JengTube signs in with Google Play services and calls the official YouTube Data API v3. Google
only lets an app do that once it's registered in a Google Cloud project you own. It's free and
takes about 10 minutes, all in a browser at https://console.cloud.google.com.

1. **Create a project.** Use the project picker at the top, then **New project**. Name it, for example, `JengTube`.
2. **Enable the API.** Go to **APIs & Services > Library**, search for **YouTube Data API v3**, and click **Enable**.
3. **Set up the consent screen.** Go to **APIs & Services > OAuth consent screen**, also called **Google Auth Platform**.
   - **App name**: JengTube. **User support email** and **developer contact**: your email.
   - **Audience**: **External**, and leave it in **Testing**.
   - **Test users**: add the Google account you'll sign in with. Only test users can sign in.
   - **Data access / Scopes**: add `https://www.googleapis.com/auth/youtube`.
4. **Create the Android client.** Go to **APIs & Services > Credentials > Create credentials > OAuth client ID**:
   - **Application type**: Android
   - **Package name**: `xyz.jeng.jengtube`
   - **SHA-1 certificate fingerprint**: the release key's SHA-1, from step 1:
     `91:06:F0:EB:20:48:10:E8:9C:A9:9C:2C:18:5A:02:77:8D:2D:41:6F`
5. Open JengTube and go to **Settings > Account > Sign in with Google**, or use the button on the Subscriptions tab.
   - Pick your account.
   - Google warns **"Google hasn't verified this app"**. That's expected for your own unverified app: tap **Continue**.
   - Allow YouTube access.

Notes:
- **Error "isn't set up for this app yet"**: the Android client in step 4 is missing, or the package name or SHA-1 doesn't match exactly.
- **Testing mode**: Google may ask you to sign in again about once a week. To stop that, publish the app on the consent screen ("In production"); it stays unverified, which is fine for personal use.
- **Daily quota**: 10,000 units a day for free. Reading your feed costs about one unit per channel. A like, subscribe or playlist save costs 50.
- **Watch Later**: the API doesn't give access to it. Use your own playlists instead.
