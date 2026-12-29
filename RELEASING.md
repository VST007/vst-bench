# Releasing VST Bench

Only the owner pushes the tag and presses **Publish release**.

## Once: the signing key

The real key is never in the repo. Without it no update can ever be installed.
A repo that builds with it needs two secrets (Settings > Secrets and variables > Actions): `RELEASE_KEYSTORE_BASE64` and `RELEASE_KEYSTORE_PASSWORD`.
`ci/signed.sh` refuses any other key.

## Every release

1. Raise `versionCode` and `versionName`, add `release-notes/<version>.md` (3 to 6 lines like `- **Title:** text`, they are also the app's What's new), and merge into `main` of the public repo.
2. `git tag v0.9.9` and `git push origin v0.9.9` (from PowerShell). The commit it points to must not say `[skip ci]`, or GitHub starts nothing. The **Release** workflow makes a draft with the signed APK, its checksum and `app.json`.
3. Install the APK of the draft over the version before and test it.
4. Press **Publish release**. Leave "Set as a pre-release" off and "Set as the latest release" on: phones read `app.json` from the latest release, so that is all it takes. No GitHub Pages.

**Took out a bad release?** Delete it or make it a draft: phones then read the release before it. Phones that already updated can't go back, so fix it with a higher version.

A signed APK without a release: Actions > Android build > Run workflow, with **signed** ticked.
