package app.markgyoni.patches.beeper.settings

import app.markgyoni.patches.shared.SETTINGS_CLASS
import app.markgyoni.patches.shared.fillPlaceholder
import app.markgyoni.patches.shared.toSmaliString
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch

private const val STRING = "Ljava/lang/String;"

private object BooperApplicationOnCreateFingerprint : Fingerprint(
    definingClass = "Lcom/beeper/chat/booper/BooperApplication;",
    name = "onCreate",
    returnType = "V",
    parameters = listOf(),
)

/** Sections of the Morphe settings page, in the order of the page. */
internal enum class SettingsSection(val title: String) {
    INBOX("Inbox"),
    CHATS("Chats"),
    PRIVACY("Privacy"),
    ADVANCED("Advanced"),
    GOOGLE("Google login"),
}

private class Switch(val section: SettingsSection, val key: String, val title: String, val summary: String, val default: Boolean)

private class Link(
    val section: SettingsSection, val title: String, val summary: String,
    val packageName: String, val activityName: String, val notFoundMessage: String,
)

private val switches = mutableListOf<Switch>()
private val links = mutableListOf<Link>()

/**
 * Adds a switch to the Morphe settings page. Call it from the `execute` block of a patch that depends on
 * [settingsRegistryPatch], and read the setting in the app with `Settings.isEnabled(key)`.
 */
internal fun registerSwitch(
    section: SettingsSection,
    key: String,
    title: String,
    summary: String,
    default: Boolean = true,
) {
    switches += Switch(section, key, title, summary, default)
}

/** Adds a row to the Morphe settings page that opens an activity of another app. */
internal fun registerLink(
    section: SettingsSection,
    title: String,
    summary: String,
    packageName: String,
    activityName: String,
    notFoundMessage: String,
) {
    links += Link(section, title, summary, packageName, activityName, notFoundMessage)
}

/**
 * Adds the settings of all other patches to the app. It has no name, because the other patches need it
 * also when the user does not select "Morphe settings". The settings then keep their default values.
 */
internal val settingsRegistryPatch = bytecodePatch {
    extendWith("extensions/extension.mpe")

    execute {
        // The same patch objects can run more than once in one process.
        switches.clear()
        links.clear()

        BooperApplicationOnCreateFingerprint.method.addInstructions(
            0,
            "invoke-static/range { p0 .. p0 }, $SETTINGS_CLASS->setContext(Landroid/content/Context;)V",
        )
    }

    // This runs after all patches that depend on this one.
    finalize {
        val addSwitches = switches.sortedWith(compareBy({ it.section }, { it.title })).joinToString("\n") {
            """
                const-string v0, "${it.section.title.toSmaliString()}"
                const-string v1, "${it.key.toSmaliString()}"
                const-string v2, "${it.title.toSmaliString()}"
                const-string v3, "${it.summary.toSmaliString()}"
                const/4 v4, ${if (it.default) "0x1" else "0x0"}
                invoke-static { v0, v1, v2, v3, v4 }, $SETTINGS_CLASS->addSwitch($STRING$STRING$STRING${STRING}Z)V
            """
        }
        val addLinks = links.sortedWith(compareBy({ it.section }, { it.title })).joinToString("\n") {
            listOf(it.section.title, it.title, it.summary, it.packageName, it.activityName, it.notFoundMessage)
                .mapIndexed { index, value -> "const-string v$index, \"${value.toSmaliString()}\"" }
                .joinToString("\n") +
                "\ninvoke-static/range { v0 .. v5 }, $SETTINGS_CLASS->addLink(${STRING.repeat(6)})V"
        }

        mutableClassDefBy(SETTINGS_CLASS)
            .fillPlaceholder("registerSettings", 6, "$addSwitches\n$addLinks\nreturn-void")
    }
}
