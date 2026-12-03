# EveryDayTa 1.2.0-beta5 release guide

The release tag is `v1.2.0-beta5` on the `main` branch.

## Preflight

Run from the repository root:

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin :app:lintDebug :app:assembleRelease
```

Connected instrumentation remains a device/emulator gate:

```bash
./gradlew :app:connectedDebugAndroidTest
```

The release build is unsigned unless signing is configured outside version control. Do not distribute `app/build/outputs/apk/release/app-release-unsigned.apk` as a production APK.

## Publish the source release

```bash
git add -A
git diff --cached --check
git commit -m "Release EveryDayTa v1.2.0-beta5"
git tag -a v1.2.0-beta5 -m "EveryDayTa v1.2.0-beta5"
git push origin main
git push origin v1.2.0-beta5
gh release create v1.2.0-beta5 --repo chrissyhroberts/EveryDayTa \
  --verify-tag --title "EveryDayTa v1.2.0-beta5" \
  --notes-file RELEASE_NOTES_v1.2.0-beta5.md
```

Review the staged diff before committing. Never include credentials, QR contents, signing keys or local database files. If a signed APK is later produced with an external release key, upload it only after verifying its signature and provenance.
