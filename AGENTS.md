# Aftermath repository instructions

## App versions and releases

- Keep the Android version in `defaultConfig` in `app/build.gradle.kts`. Preserve `versionName` and `versionCode` during feature development, bug fixes, and CI changes. Advance both once when preparing a release.
- Use `MAJOR.MINOR.PATCH` for releases. Bump the patch for compatible fixes, the minor for compatible features, and the major for breaking changes. Start with `1.0.0` and version code `1`.
- Increment `versionCode` by at least one from the highest published APK so Android can install the new release as an update. Keep the name and code changes in the same commit.
- Run the relevant tests and build the release APK before preparing a release. Start the Android release workflow manually on the release commit's branch when the user requests publication. It signs and verifies the APK, then publishes the GitHub Release for `v<versionName>`.
- Keep the signing keystore and credentials in GitHub Actions secrets. Use the existing signing key for upgrades.
