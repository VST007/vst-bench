# VST Bench

<p>
<a href="https://github.com/VST007/vst-bench/releases/latest"><img align="middle" src="https://img.shields.io/github/v/release/VST007/vst-bench?style=for-the-badge&label=Download&color=F2B84B" alt="Download the latest version"></a>
<a href="https://youtu.be/estShOka694"><img align="middle" src="https://img.shields.io/badge/Watch_on-YouTube-FF3B3B?style=for-the-badge&logo=youtube&logoColor=white" alt="Watch the video on YouTube"></a>
<a href="https://github.com/VST007/vst-bench/releases"><img align="middle" src="https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2FVST007%2Fvst-bench%2Fbadge%2Fdownloads.json" alt="Downloads"></a>
<a href="https://github.com/VST007/vst-bench-phones/issues/new?template=problem.yml"><img align="middle" src="https://img.shields.io/badge/report_a-problem-6B717C" alt="Report a problem"></a>
</p>

A free, open-source Android benchmark from the VelianSpeaksTech channel. It shows how fast your phone is, and how much of that speed is left when it gets hot.

<p>
<img src="docs/screenshots/tests.jpg" width="24%" alt="The start screen: 56% of the CPU speed kept after 20 minutes, and the four tests">
<img src="docs/screenshots/gpu.jpg" width="24%" alt="A GPU test: the 3D scene with a glowing knot, 1,022 points and 35.7 frames per second">
<img src="docs/screenshots/compare.jpg" width="24%" alt="Compare: your phone next to the phones tested by VST">
<img src="docs/screenshots/hood.jpg" width="24%" alt="Under the hood: temperatures, core speeds, battery used and the score per job">
</p>

## Add your phone in one tap

No GitHub account needed.

1. **Test.** Run a test. A heat test needs the full 20 minutes, with the case off and the phone on a bare table.
2. **Tap Send.** Open the result and tap "Send my result". You see every line first, and the result will be public.
3. **See your phone in the app.** VST checks every result. Once it's approved, your phone appears in Compare under "From the community". The list updates by itself, usually within a day, with no new app version needed.

<img src="docs/screenshots/send.jpg" width="30%" alt="The end of the send screen: the last lines of the result, an optional name and the button Send">

Nothing is sent without your tap. It goes through a small helper that VST runs on Cloudflare to a public page on GitHub: [how sending works](PRIVACY.md#when-you-send-a-result).

## About this version

**This is a beta.** Tested on Samsung, Google Pixel, OPPO and Redmi phones. Others should work too, but may hide some details.

**Private by design.** No ads, no accounts, no tracking. The app goes online for new versions and the list of tested phones. A result is only sent when you tap Send: through a small helper on Cloudflare to a public page on GitHub. More: [Privacy](PRIVACY.md).

## Install

1. On your phone (Android 13 or newer), open the [latest release](https://github.com/VST007/vst-bench/releases/latest) and download the `.apk` file.
2. Open it. Android may ask you to allow installs from your browser.
3. The app tells you about new versions. Tap Update, open the file your browser downloads and install it. Your results stay.

Each release lists the APK's SHA-256, so you can check that your download is the original file.

## The tests

- **CPU test, 1 min:** one core (opening apps, scrolling) and all cores (heavy work, such as exporting a video).
- **GPU test, 1 min:** our own 3D scene, drawn at the same size on every phone. Matters for games.
- **CPU and GPU heat test, 20 min:** a throttling test. Full load all the time, with a score every 10 seconds. The result is the peak, the speed at the end and how much the phone keeps. 5 and 10 minutes are possible too, but only 20-minute runs are compared.

1,000 points is a Samsung S25 Ultra. 2,000 would be twice as fast. Every phone does exactly the same work.

## For the highest score

Some phones hold back their speed in their normal mode. Turn on the fastest mode first:

- **OPPO:** High performance mode
- **Xiaomi and Redmi:** Ultimate mode
- **Samsung:** Standard is already the fastest
- **Pixel:** has only one mode

Before the CPU test the app checks how much of its top speed your phone gives it. Under 80% it says what helps, and checks again when you come back.

The app asks for the mode after every test and keeps fastest and normal results apart:

- **Fastest:** what the phone can do in its highest mode. This is the main ranking.
- **Normal:** everyday speed, what most of your other apps get.
- **Held back by the phone:** even in its fastest mode, the phone gave VST Bench less than 80% of its top speed. The chip can do more, so the one-core score isn't ranked.

VST Bench shows how fast your phone can be, and how fast it lets you be.

## For a fair result

**Don't test right after installing.** Wait a few minutes, close all apps, turn on airplane mode, then test. Right after an install a phone still works in the background.

Start with a cool phone, over 50% battery and no charger. Take off the case, lay it on a bare table and don't use it during the test. The app asks for this before every heat test. You can start without it, but then the result can't be sent.

Heat tests make the phone hot. The app stops a test at 50 °C battery temperature, when Android reports an emergency heat level, or under 10% battery.

## What else is in it

- **Compare:** your phone next to the phones tested by VST and phones from the community, in fastest and normal mode. Refresh gets the newest list.
- **Slow result?** The app says how much of its speed your phone reached, what to check, and how much faster the next run was.
- **Your runs:** compare your own results, for example before and after an update.
- **Under the hood:** core speeds, heat warnings, battery used and the score per job.
- **Phone info:** chip, memory, screen, battery and sensors.
- **Share:** your score as a picture.
- **Send my result:** in one tap, or with your own GitHub account. VST checks every result and decides what gets into the app. A result from one person shows as "not confirmed yet" until a second person gets about the same. [See all results and what was decided](https://github.com/VST007/vst-bench-phones/issues) and [what the labels mean](https://github.com/VST007/vst-bench-phones#what-the-labels-mean).

## What it can't tell you

- **How a phone feels.** Smooth animations, app start times and camera quality aren't measured.
- **Exact differences.** Two runs of the same phone can differ by about 2%, heat tests by more. A warm room or a case changes the result too.
- **The same as other benchmarks.** The points can't be compared with those of Geekbench or Antutu.
- **Everything about the chip.** Some phones hide their core speeds or temperatures. The app then says so and doesn't guess.

## Problems

[Report a problem](https://github.com/VST007/vst-bench-phones/issues/new?template=problem.yml) (needs a free GitHub account). Issues are public.

## How it is built

**Who makes this?** I'm VelianSpeaksTech, a tech reviewer on YouTube. I co-build this app with Claude, an AI assistant: we trade ideas, Claude writes the code, and I test it on my own phones, call out what needs fixing, and decide what ships. All the code is public, so anyone can check how the scores are made.

Kotlin for the app, C++ for the tests, minSdk 33. Every answer of the CPU jobs and the picture of the 3D scene are checked, so a phone can't skip work.
GitHub Actions runs the tests, builds the APK and uses the app on an emulated phone (`ci/smoke.py`). Making a release: [RELEASING.md](RELEASING.md).

## License

The code is under the [GNU General Public License v3.0](LICENSE): you may use, change and share it, and changed versions
that you share must stay open under the same license. Fonts and libraries: [CREDITS.md](CREDITS.md).

This project is not connected to Samsung, Google, OPPO, Xiaomi or any other phone maker.
