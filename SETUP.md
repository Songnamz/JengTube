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

## 3. Google sign-in (later phase)

This part will be written when Google account sync is added. You'll need the signing key's SHA-1 fingerprint for the Android OAuth client. Print it with:

```bash
openssl pkcs12 -in jengtube-release.p12 -nokeys | openssl x509 -noout -fingerprint -sha1
```
