# Releasing

Releases are built, tested, signed and published by the [release workflow](.github/workflows/release.yml) when a
version tag is pushed. All it needs is a signing key of your own, set up once as described below. This works the same
for this repository and for forks.

## Versions

The tag is the app's version: `v1.2.3` for a release, `v1.2.3-alpha1`, `v1.2.3-beta1` or `v1.2.3-rc1` (numbers 1 to
29) for a pre-release, which GitHub marks as such. Other tags are refused by the build.

Android only installs an update whose version code is at least as high as the installed one, so the code grows with
every version, pre-releases included:

```
1.2.0-alpha1 < 1.2.0-alpha2 < 1.2.0-beta1 < 1.2.0-rc1 < 1.2.0 < 1.2.1-beta1 < 1.2.1
```

The code is `major × 1,000,000 + minor × 10,000 + patch × 100 + stage`: the stage is 1–29 for alpha, 31–59 for
beta, 61–89 for rc and 99 for the final release (`1.0.0-beta2` → `1000032`, `1.2.3` → `1020399`). Minor and patch go
up to 99. See [`AppVersion.kt`](build-logic/convention/src/main/kotlin/AppVersion.kt).

## Releasing your own fork

A fork is signed with a different key, and Android never lets an app be updated with a different key. If your fork
keeps the package name, it can't be installed next to the original, and neither can update the other. Before your
first release, give it a package name of your own: change `applicationId` in [`app/build.gradle.kts`](app/build.gradle.kts)
(for example to `io.github.<you>.fileexplorer`). Leave `namespace` as it is; it only names the code's packages.
Changing the app's name (`app_name` in `app/src/main/res/values/strings.xml`) helps people tell the two apps apart.

## The signing key

Every release has to be signed with the same key: Android installs an update only if its key matches the installed
app's. The workflow therefore refuses to publish without one, rather than sign with a throwaway key that no later
release could match.

> **If you lose the key or its password, no update can ever be published again.** Users would have to uninstall the
> app (losing its settings and saved connections) to install a release signed with a new key. Back it up (step 4)
> before you publish anything.

You need `keytool`, which comes with every JDK (`keytool -version`), and the [GitHub CLI](https://cli.github.com/)
(`gh`) for step 3, or a browser.

### 1. Create the key

Once, ever, and outside the repository (`*.jks` is ignored by git, but the key doesn't belong next to the code):

```sh
mkdir -p ~/keys && cd ~/keys
keytool -genkeypair -v -keystore fileexplorer-release.jks -alias fileexplorer \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Your Name"
```

- It asks for a password: choose a strong one and save it in your password manager right away.
- The keystore is a PKCS12 file, where the key's password is the keystore's password. If `keytool` asks for a key
  password, use the same one.
- `-dname` is the name in the certificate, which anyone can read from the APK. Any name works.
- `-validity 10000` is about 27 years; the key must outlive the app.

### 2. Note the fingerprint

```sh
keytool -list -v -keystore fileexplorer-release.jks | grep -E "Alias|SHA256"
```

The SHA-256 fingerprint identifies your releases. Publishing it (in your README, for example) lets users and tools like
[Obtainium](https://github.com/ImranR98/Obtainium) check that an APK really comes from you.

### 3. Add the repository secrets

The workflow reads four secrets. With the GitHub CLI, from the repository's folder (`gh secret set` reads the value
from a prompt or from its input, so nothing ends up in your shell history):

```sh
base64 -w0 ~/keys/fileexplorer-release.jks | gh secret set RELEASE_KEYSTORE_BASE64
gh secret set RELEASE_KEYSTORE_PASSWORD     # prompts for the password
gh secret set RELEASE_KEY_PASSWORD          # the same password again
echo -n fileexplorer | gh secret set RELEASE_KEY_ALIAS
gh secret list                              # all four should be listed
```

On macOS, use `base64 -i ~/keys/fileexplorer-release.jks` instead of `base64 -w0 …`.

Or in the browser: the repository's Settings → Secrets and variables → Actions → New repository secret, for each of:

| Secret                      | Value                                                     |
|-----------------------------|-----------------------------------------------------------|
| `RELEASE_KEYSTORE_BASE64`   | the output of `base64 -w0 ~/keys/fileexplorer-release.jks` |
| `RELEASE_KEYSTORE_PASSWORD` | the keystore password                                     |
| `RELEASE_KEY_PASSWORD`      | the same password                                         |
| `RELEASE_KEY_ALIAS`         | `fileexplorer` (the `-alias` from step 1)                 |

Secrets aren't copied into forks: a fork has to add its own (with its own key).

### 4. Back it up

Keep at least two copies of the `.jks` file in different places, each with the password stored apart from it: for
example the file and the password in your password manager, and an offline copy on a USB stick. Never commit the key,
and never send it anywhere unencrypted.

### 5. Try it with a pre-release

```sh
git tag v1.0.0-beta1
git push origin v1.0.0-beta1
```

The workflow runs the tests and lint, builds the APK and publishes a pre-release with it (Actions tab; it takes a few
minutes). Then download the APK from the release and check its signature with `apksigner` from the Android SDK's
build tools:

```sh
apksigner verify --print-certs file-explorer-1.0.0-beta1.apk | grep SHA-256
```

It must show the fingerprint from step 2.

## Publishing a release

1. Make sure `main` is what you want to release and CI is green.
2. Tag and push: `git tag v1.2.3 && git push origin v1.2.3` (or `v1.2.3-beta1` for a pre-release).
3. The release appears under Releases with the APK and notes generated from the commits since the last release.
   Edit the notes there if you like.

If the workflow fails, the tag stays but nothing is published. Fix the cause, then delete and push the tag again:
`git push origin :v1.2.3 && git tag -d v1.2.3`, then tag the fixed commit.

## Elsewhere

- **Google Play:** with Play App Signing, Google keeps the key users' devices see. The key from this guide is then your
  upload key, and a lost upload key can be reset through Google.
- **F-Droid** builds the app from source and signs it with its own key, so its builds can't update GitHub releases
  and the other way round (unless it's set up for reproducible builds with your signature).
