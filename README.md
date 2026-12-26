# Beeper patches for Morphe

Patches for the [Beeper](https://play.google.com/store/apps/details?id=com.beeper.android) Android app (`com.beeper.android`), for use with [Morphe](https://morphe.software).

This is a fork of [CharlesAttend/beeper-morphe-patch](https://github.com/CharlesAttend/beeper-morphe-patch), updated for newer Beeper versions and with more patches.
The original "Hide transcribe button" and "Inbox order option" patches are by CharlesAttend.

## How to use these patches

Click the button below, or add this repository URL to Morphe Manager manually: https://github.com/markgyoni/beeper-patches

<a href="https://morphe.software/add-source?github=markgyoni/beeper-patches">
  <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
</a>

> [!IMPORTANT]
> A patched app has a different signature, so it cannot be installed over the Play Store version.
> You must uninstall Beeper first, which removes its local data. **Save your Beeper recovery code before you do that**, or you can lose access to encrypted chats.

### Settings

The "Morphe settings" patch adds a **Morphe** page at the bottom of the Beeper settings. You can turn the other patches on and off there, without patching the app again.

### Google login

Google Play services refuse the login of an app with a different signature. The "Google login" patch uses MicroG for the login instead:

1. Install [MicroG](https://github.com/MorpheApp/MicroG-RE/releases/latest) **8.0.0 or newer** (`app.morphe.android.gms`). Older versions have another package name and do not work.
2. Tap "Continue with Google" in Beeper, and add your Google account to MicroG when it asks.

Only the login uses MicroG. Notifications still use Google Play services.

## Patches list

<!-- PATCHES_START EXPANDED -->
> **[v1.3.0-dev.4](https://github.com/markgyoni/beeper-patches/releases/tag/v1.3.0-dev.4)**&nbsp;&nbsp;•&nbsp;&nbsp;`dev`&nbsp;&nbsp;•&nbsp;&nbsp;15 patches total
<details open>
<summary>📦 Beeper&nbsp;&nbsp;•&nbsp;&nbsp;15 patches</summary>
<br>

**Package name:** `com.beeper.android`

**🎯 Supported versions:**

| 4.70.3 |
| :---: |

| 💊&nbsp;Patch | 📜&nbsp;Description | ⚙️&nbsp;Options |
|----------|----------------|-----------|
| [App icon](#app-icon) | Unlocks the custom app icons of the Beeper Plus plan. Restart Beeper after a change. |  |
| [Developer tools](#developer-tools) | Adds a switch that shows the internal developer tools of Beeper in its settings. It is off by default, because some of the tools can delete data. |  |
| [Disable usage analytics](#disable-usage-analytics) | Turns off the RudderStack usage analytics. Crash reports are still sent to Beeper. |  |
| [Edit history](#edit-history) | Adds a switch that saves the old text when a message is edited. Tap the "Edited" label of a message to see it. It is off by default. Only works for edits that arrive while it is on. |  |
| [Google login](#google-login) | Makes "Continue with Google" work in the patched app. Needs MicroG 8 or newer from Morphe. Notifications and everything else still use Google Play services. |  |
| [Hide merge suggestions](#hide-merge-suggestions) | Hides the suggestions to merge a chat with another one, in the chat and in its info screen. Chats can still be merged by hand. |  |
| [Hide rating and update popups](#hide-rating-and-update-popups) | Hides the "Rate Beeper" and Google Play update popups in the inbox. Popups about sync, verification and the recovery code are kept. |  |
| [Hide transcribe button](#hide-transcribe-button) | Hides the transcribe button below voice messages in chats. Existing transcriptions and auto-transcribe are not changed. |  |
| [Hide upgrade banners](#hide-upgrade-banners) | Hides the subscription warning in the inbox, the "Upgrade for more" text when you add chat accounts, and the Incognito Mode trial advert. It does not change what your plan includes. |  |
| [Inbox order option](#inbox-order-option) | Adds an "Oldest first" item to the menu of the inbox title. When it is on, the main inbox shows the oldest chats first. Pinned chats and the other spaces keep their order. |  |
| [Incognito](#incognito) | Unlocks the incognito mode of the Beeper Plus plan. Restart Beeper after a change. |  |
| [Keep deleted messages](#keep-deleted-messages) | Adds switches that keep the text of messages that others delete, and of disappearing messages. Both are off by default. Only works for messages that are removed while the patch is on. |  |
| [Labels](#labels) | Unlocks the labels of the Beeper Plus plan. Restart Beeper after a change. |  |
| [Merged chats](#merged-chats) | Keeps all merged chats merged and removes the limit on how many chats can be merged, like the Beeper Plus plan. Restart Beeper after a change. |  |
| [Morphe settings](#morphe-settings) | Adds a "Morphe" page at the bottom of the Beeper settings, where the other patches can be turned on and off. Without this patch, the other patches use their default settings. |  |

</details>

<!-- PATCHES_END -->

## Development

To add a patch to the Morphe settings page, let it depend on `settingsRegistryPatch`, call `registerSwitch` in its `execute` block,
and check `Settings.isEnabled(key)` in the app code (`returnEarlyIfEnabled` does this for simple patches).

1. Set up a GitHub personal access token with the `read:packages` scope, as the
   [patcher setup guide](https://github.com/MorpheApp/morphe-patcher/blob/main/docs/2_1_setup.md#-prepare-the-environment) describes.
   The Morphe libraries come from GitHub Packages.
2. Build the patch bundle with `./gradlew :patches:buildAndroid`.
   The bundle is at `patches/build/libs/patches-*.mpp`.
3. Apply the bundle with [Morphe Desktop](https://github.com/MorpheApp/morphe-desktop), or load it in Morphe Manager.

Changes go to the `dev` branch first, which makes pre-releases. Merge `dev` into `main` to make a stable release.
Releases are made by `release.yml` with semantic-release. Use [conventional commit](https://www.conventionalcommits.org) messages:
`feat:` and `fix:` make a new release, and `chore:` does not.

The "Disable usage analytics", "Hide rating and update popups", "Hide upgrade banners" and "Developer tools" patches were written after looking at the Beeper patches in
[zee-morphe-patches](https://github.com/zahid450/zee-morphe-patches) (GPLv3).
The "Google login" patch is a changed copy of the "GmsCore support" patch from the same project, which is based on the
[Morphe patches](https://github.com/MorpheApp/morphe-patches). The source files have the original notices.

This project is based on the [Morphe patches template](https://github.com/MorpheApp/morphe-patches-template).
It is not part of the Morphe project.
