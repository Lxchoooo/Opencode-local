# OpenCode Local for Android

Work with a coding agent, editor and terminal on an ARM64 device running Android 10 or later. This independent project is based on [OpenCode](https://github.com/anomalyco/opencode).

**[Android 10–12 · Compatibility APK](https://github.com/taldoshawn/Opencode-local/releases/download/v1.4.0/OpenCode-1.4.0-Android10plus-ARM64.apk)** · **[Android 13+ · Original APK](https://github.com/taldoshawn/Opencode-local/releases/download/v1.4.0/OpenCode-1.4.0-arm64.apk)** · [Release assets](https://github.com/taldoshawn/Opencode-local/releases/tag/v1.4.0) · [Português](README.md)

Open the APK to install it. Both editions are version 1.4.0 (versionCode 104) and require ARM64. The Android 10+ build installs separately as OpenCode Local 10+ (`ai.opencode.standalone.compat10`); the original uses `ai.opencode.standalone.shared` and requires Android 13.

**Updating to 1.4.0** · Version 1.4.0 uses a new signing key generated exclusively for this release. Therefore neither 1.4.0 APK can update over a 1.3.0 APK, including on Android 13+. Export your projects, uninstall the old app and install 1.4.0; uninstalling removes its private data. The new public certificate and its SHA-256 are attached to the [1.4.0 release](https://github.com/taldoshawn/Opencode-local/releases/tag/v1.4.0).

Version 1.4.0 adds the built-in **Jailbreak** agent with the supplied instructions automatically, a startup notice explaining All Files Access with a settings shortcut, a root-detected notice and root-manager settings button, and removes the diagnostics-only restriction from authorized ADB and root routes.

Create a test project, configure your model provider, then choose Plan, Build or Jailbreak. To try Codex, run the local check in engine settings first. Device testing is still pending. Providers may receive your files and charge for usage. This edition can access paths outside the conversation directory within the app’s permissions.

For builds, download the **source.zip** asset with native libraries or follow the [build guide](docs/BUILD.md). Verify both 1.4.0 APKs with [SHA256SUMS](https://github.com/taldoshawn/Opencode-local/releases/download/v1.4.0/SHA256SUMS). See [MIT license](LICENSE) and [third-party notices](app/src/main/assets/licenses/STANDALONE-NOTICE.txt).
