# Privacy

VST Bench has no accounts, no ads and no analytics. No results and no details of your phone are sent unless you tap Send or share them yourself.

## What the app connects to

Without a tap, only GitHub. Like any website you open, it sees your phone's IP address and which file was asked for.

- **Is there a newer version?** `github.com` and its download server, at most once a day when you open the app, or when you tap "Check for updates". You can turn the daily check off on the About page.
- **The list of tested phones:** `raw.githubusercontent.com`, together with that check, or when you tap Refresh in Compare.
- **An update:** your browser downloads it from `github.com`, only after you tap Update.
- **Sending a result:** VST's helper on Cloudflare, only after you tap Send. See below.

GitHub's own privacy policy applies to these requests. Links open in your browser.

## What stays on your phone

Your results, their names and power modes, and your settings. They are not part of Android's backup. Uninstalling the app deletes them, so share your results first if you want to keep them.

## When you send a result

- The app first shows every line. **Send** passes them to a small helper that VST runs on Cloudflare. It checks the result and posts it on [GitHub](https://github.com/VST007/vst-bench-phones/issues), where **everyone can see it**.
- **What is sent:** phone and model, chip, memory, Android and system version, security patch, scores, core speeds, power mode, battery saver, battery level and temperature, heat warnings and the version of the app. For heat tests also the score per minute, and whether the case was on and where the phone was. Plus the app number, a check code, and your Telegram or YouTube name if you typed one.
- **The app number** is random. The app makes it when you open the send screen for the first time, and only sends it with a result. It links the results that come from one phone. Uninstalling the app deletes it.
- **Your IP address:** Cloudflare sees it, like any website you open. The helper doesn't store it or pass it on, and keeps no log and no copy of your result.
- **With your own GitHub account** the same lines open in a form in your browser, and your GitHub name is public too. Nothing is sent before you submit it.
- **To have a result removed**, open an issue on GitHub or write in the [VST chat on Telegram](https://t.me/VSTchat), with your app number.

The privacy policies of [Cloudflare](https://www.cloudflare.com/privacypolicy/) and [GitHub](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement) apply too. The helper's code is in `helper/worker.js`.

## When you share

- **A picture** shows your phone's name, the score and the power mode.
- **A result file** also holds the technical details: the exact model, chip, Android version and build, core speeds, temperatures and battery level during the test, and the time.

The app never adds a serial number, a location or an account of yours.

## Permissions

Only one: **Internet**, to look for updates, to get the list of phones, and to send a result after your tap.

The app has no access to your photos, files, location or contacts.

## Questions

[Open an issue on GitHub](https://github.com/VST007/vst-bench-phones/issues/new?template=problem.yml). Issues are public, so please leave out personal details.
