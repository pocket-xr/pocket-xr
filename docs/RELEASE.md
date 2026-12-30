# GitHub releases

GitHub builds and signs the official Pocket XR APK, the Google Play bundle and the add-on
(`.github/workflows/release.yml`). Nobody types the release key's password.

1. On main, raise `versionCode` and `versionName` in `app/build.gradle.kts` and add the version to CHANGELOG.md.
2. On GitHub: Actions, Release, Run workflow, on main. Leave "What to sign" on app.
3. "Build" runs the tests and both builds, without any key. "Sign" then waits: press Review deployments, look at the
   version and commit in the run's summary, and approve it.
   That button is on GitHub's website; its phone app doesn't have it.
4. It ends with a draft release holding the signed APK, already checked, and a `google-play` file on the run with the
   bundle, its mapping and SHA256SUMS. Look the draft over and press Publish release. The bundle goes to Play Console
   (docs/PLAY.md) and `release/play`.

A test build works the same way: push its commit with a version of its own (as `1.9.0.1-xbx3dtest1`), pick "test build"
and give the full commit SHA. It ends as a draft pre-release, never Latest. "add-on" builds the add-on from main.

## The Glasses Bridge

The bridge holds VITURE's SDK, which may be shared only inside the finished app, so GitHub signs it but doesn't build it.

1. Build it on the PC with the SDK: `./gradlew --no-daemon :app:assembleRelease :app:packLibusbSource`.
2. Put the APK, named `bridge.apk`, in a draft release tagged `bridge-unsigned-v0.3.0` (with its version). Never publish
   that draft, and never upload the APK as a workflow artifact, which anyone signed in to GitHub could download.
3. Actions, Release Glasses Bridge, Run workflow, on main, with the version and the APK's SHA-256. Approve it as above.
4. It ends with a draft pre-release, `bridge-v0.3.0`. Before publishing, attach the libusb source zip that
   `packLibusbSource` made (LGPL) and write the notes. Then delete the unsigned draft.

## Setting up the keys

Once, on the Windows PC that has them, with the GitHub CLI signed in:

```powershell
powershell -ExecutionPolicy Bypass -File tools\release\setup-windows.ps1
```

It asks for the release key's password, checks that it opens the right key, and puts that key and the Google Play upload
key in this repository's `release` environment, which gives them only to a run from main that a reviewer has approved.
Signing happens in a job of its own that runs no Gradle and none of the built commit's code. Pull requests try the same
steps with stand-in keys. GitHub can't give a key back, so the owner keeps their own copy of both keys and passwords.

# By hand, on a PC

How to build and sign without GitHub. Google Play bundles are built separately
(docs/PLAY.md); never pass `-Ppocketxr.play=true` in the same Gradle run as the GitHub APK.

## The NPU parts

On phones with the Exynos 2500 (the Galaxy Z Flip 7), the GitHub release runs the hand models on the phone's NPU
(`NpuHandEngine`, docs/HAND-TRACKING.md). That needs four files that are not in this repository, because the licence of
the models compiled with Samsung's SDK is not yet checked:

- `assets/npu/hand_detector_e9955.tflite` and `assets/npu/hand_landmarks_e9955.tflite`: MediaPipe's palm detector and
  hand landmark models compiled for the Exynos 2500's NPU.
- `jniLibs/arm64-v8a/libLiteRt.so`: our LiteRT v2.3.2 build, which exports what the Samsung dispatch needs.
- `jniLibs/arm64-v8a/libLiteRtDispatch_Samsung.so`: the Samsung NPU dispatch.

They live in the project's private repository, in `app/src/npu`. `tools/fetch-npu.sh` copies them from a pinned commit
there into `app/src/npu` here (gitignored) and checks each one's SHA-256. `app/build.gradle.kts` adds that folder to the
build unless `-Ppocketxr.play=true` is set. Without it, or in the Play build, hand tracking runs MediaPipe on the GPU or
CPU. Only someone with read access to the private repository can fetch them; everyone else's builds work without them.

1.1.13 was built without this step, so it had no NPU hand tracking. Every GitHub release from 1.1.14 on runs it.

## Steps

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts` and add the version to CHANGELOG.md.
2. Fetch the NPU parts (Git Bash, from the repository root):

   ```
   bash tools/fetch-npu.sh
   ```

3. Run the tests and build the signed APK in one PowerShell window, typing the release key's password when asked. The
   key's file and alias are in Mike's `~/.gradle/gradle.properties` (`pocketxr.storeFile`, `pocketxr.keyAlias`); the
   password is never stored. Use Android Studio's JBR and Gradle 9.8.2 (AGP 9.5 needs Gradle 9.6 or later):

   ```
   $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
   $env:POCKETXR_STORE_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host "Release key password" -AsSecureString)).Password
   gradle :core:test :app:testDebugUnitTest :app:assembleRelease "-Ppocketxr.official=true"
   ```

   - The prompt must hide what you type (`-AsSecureString`). A plain `Read-Host` shows the password on screen and in
     the terminal's scrollback (1.2.5).
   - Keep the quotes around `-Ppocketxr.official=true`: unquoted, PowerShell splits it at the dot and Gradle looks for a
     task called `.official=true`.
   - Close the window afterwards, so the password doesn't stay in its environment.

4. Copy `app/build/outputs/apk/release/app-release.apk` to `pocketxr-x.y.z.apk` and check it:

   ```
   apksigner verify --print-certs pocketxr-x.y.z.apk
   bash tools/check-npu.sh pocketxr-x.y.z.apk
   ```

   The certificate's SHA-256 must be the release key's, as in README.md
   (`33:EA:D4:CD:...:93:AD`), and check-npu.sh must say OK.

5. Publish the release with the tag `vx.y.z`, the APK attached, marked Latest, and the release key's fingerprint at the
   end of the notes.
