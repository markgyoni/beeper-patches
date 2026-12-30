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

### Transcription service

The "Transcription service" patch can send voice messages to another service than Beeper. Set it up in **Settings > Morphe > Transcription service**:

- **OpenRouter**: enter an API key, and choose one of its transcription models. OpenRouter bills the transcriptions to your account.
- **Self-hosted server**: enter the `https` address of a server with an OpenAI-compatible `/v1/audio/transcriptions` API, for example [Speaches](https://github.com/speaches-ai/speaches), and choose a model. The API key is optional.

Voice messages go to Beeper until you save one of these. If you use your own service, restart Beeper once to remove its limit of free transcriptions.

### Saved messages

"Keep deleted messages" and "Edit history" are off until you turn them on in the Morphe settings. Everything is only on the phone. Saved texts are deleted after 90 days.

With "Keep deleted media in the chat", a photo, video, voice message or file that someone else deletes stays in the chat where it was sent, with a "Deleted" label. To remove it, delete the message yourself. If the file was not downloaded before the message was deleted, it can be impossible to open. View-once media is not kept after you view it.

### Telemetry

"Disable telemetry" stops the reports that the app sends about you and your phone: usage analytics (RudderStack and Beeper's event server), crash and performance reports (Sentry), bridge metrics, and the notification and ML Kit statistics of Google. Bug reports that you write yourself are still sent, with the logs of the app.

Beeper is still a messaging service: its servers still handle your account, messages, bridge status and notifications. The WhatsApp connection also still sends the statistics that WhatsApp expects from its own apps.

## Patches list

<!-- PATCHES_START EXPANDED -->
> **[v1.3.0-dev.11](https://github.com/markgyoni/beeper-patches/releases/tag/v1.3.0-dev.11)**&nbsp;&nbsp;•&nbsp;&nbsp;`dev`&nbsp;&nbsp;•&nbsp;&nbsp;17 patches total
<details open>
<summary>📦 Beeper&nbsp;&nbsp;•&nbsp;&nbsp;17 patches</summary>
<br>

**Package name:** `com.beeper.android`

**🎯 Supported versions:**

| 4.70.3 |
| :---: |

| 💊&nbsp;Patch | 📜&nbsp;Description | ⚙️&nbsp;Options |
|----------|----------------|-----------|
| [App icon](#app-icon) | Unlock the custom app icons of Beeper Plus. |  |
| [Clean links](#clean-links) | Remove tracking parameters from the links that you open. |  |
| [Developer tools](#developer-tools) | Show the developer tools of Beeper in its settings. Off by default. |  |
| [Disable telemetry](#disable-telemetry) | Stop all usage analytics, automatic crash reports and metrics. |  |
| [Edit history](#edit-history) | Save the old text of edited messages. Off by default. |  |
| [Google login](#google-login) | Make "Continue with Google" work with MicroG 8 or newer. |  |
| [Hide merge suggestions](#hide-merge-suggestions) | Hide the suggestions to merge chats. |  |
| [Hide rating and update popups](#hide-rating-and-update-popups) | Hide the "Rate Beeper" and update popups in the inbox. |  |
| [Hide transcribe button](#hide-transcribe-button) | Hide the transcribe button below voice messages. |  |
| [Hide upgrade banners](#hide-upgrade-banners) | Hide the Beeper Plus adverts and the subscription warning. |  |
| [Inbox order option](#inbox-order-option) | Add an "Oldest first" option to the inbox menu. |  |
| [Incognito](#incognito) | Unlock the incognito mode of Beeper Plus. |  |
| [Keep deleted messages](#keep-deleted-messages) | Keep the text and media of deleted and disappearing messages. Off by default. |  |
| [Labels](#labels) | Unlock the labels of Beeper Plus. |  |
| [Merged chats](#merged-chats) | Keep all merged chats merged, without the free plan limit. |  |
| [Morphe settings](#morphe-settings) | Add a Morphe page to the Beeper settings to control the patches. |  |
| [Transcription service](#transcription-service) | Transcribe voice messages with OpenRouter or your own server. Uses Beeper until you set it up. |  |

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

The "Disable telemetry", "Hide rating and update popups", "Hide upgrade banners" and "Developer tools" patches were written after looking at the Beeper patches in
[zee-morphe-patches](https://github.com/zahid450/zee-morphe-patches) (GPLv3).
The "Google login" patch is a changed copy of the "GmsCore support" patch from the same project, which is based on the
[Morphe patches](https://github.com/MorpheApp/morphe-patches). The source files have the original notices.

This project is based on the [Morphe patches template](https://github.com/MorpheApp/morphe-patches-template).
It is not part of the Morphe project.
