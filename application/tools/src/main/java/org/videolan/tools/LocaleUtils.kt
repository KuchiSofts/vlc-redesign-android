package org.videolan.tools

import android.annotation.TargetApi
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Build
import java.util.Locale
import java.util.TreeMap

object LocaleUtils {

    fun Context.getLocales(): List<Locale> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
            ArrayList<Locale>().apply {
                for (i in 0..resources.configuration.locales.size() - 1)
                    add(resources.configuration.locales[i])
            } else
            listOf(resources.configuration.locale)

    /**
     * Get locales used in project (the one the app has translations for), prepend the given locales if provided
     *
     * @param projectLocales project locales
     * @param defaultLocaleText the default string to use for the default locale
     * @param localesToPrepend locales to prepend to the list of project locales
     * @return a [LocalePair] containing the entries and entry values for the list of locales
     */
    fun getLocalesUsedInProject(
        projectLocales: Array<String>,
        defaultLocaleText: String,
        localesToPrepend: List<Locale>? = null
    ): LocalePair {

        val localesEntry = arrayOfNulls<String>(projectLocales.size)
        for (i in projectLocales.indices) {

            val localesEntryValue = projectLocales[i]

            val locale = getLocaleFromString(localesEntryValue)

            val displayLanguage = locale.getDisplayLanguage(locale)
            val displayCountry = locale.getDisplayCountry(locale)
            if (displayCountry.isEmpty()) {
                localesEntry[i] = displayLanguage.firstLetterUppercase()
            } else {
                localesEntry[i] =
                    "${displayLanguage.firstLetterUppercase()} - ${displayCountry.firstLetterUppercase()}"
            }
        }

        //sort
        val localeTreeMap = TreeMap<String, String>()
        for (i in projectLocales.indices) {
            localeTreeMap[localesEntry[i]!!] = projectLocales[i]
        }

        val finalLocaleEntries =
            ArrayList<String>(localeTreeMap.size + 1).apply { add(0, defaultLocaleText) }
        val finalLocaleEntryValues = ArrayList<String>(localeTreeMap.size + 1).apply { add(0, "") }

        var i = 1
        for ((key, value) in localeTreeMap) {
            finalLocaleEntries.add(i, key)
            finalLocaleEntryValues.add(i, value)
            i++
        }

        localesToPrepend?.reversed()?.forEach {
            if (finalLocaleEntryValues.contains(it.language)) {
                val indexToRemove = finalLocaleEntryValues.indexOf(it.language)
                finalLocaleEntryValues.removeAt(indexToRemove)
                finalLocaleEntries.removeAt(indexToRemove)
            }
            finalLocaleEntries.add(1, it.getDisplayLanguage(it).firstLetterUppercase())
            finalLocaleEntryValues.add(1, it.language)
        }

        return LocalePair(finalLocaleEntries.toTypedArray(), finalLocaleEntryValues.toTypedArray())
    }

    fun getLocaleFromString(string: String): Locale {

        /**
         * See [android.content.res.AssetManager.getLocales]
         */
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            return Locale.forLanguageTag(string)
        }

        //Best effort on determining the locale

        val separators = arrayOf("_", "-")

        for (separator in separators) {
            //see if there is a language and a country
            if (string.contains(separator)) {
                val splittedLocale =
                    string.split(separator.toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
                if (splittedLocale.size == 2) {
                    return Locale(splittedLocale[0], splittedLocale[1])
                }
            }
        }


        return Locale(string)
    }
}

class LocalePair(val localeEntries: Array<String>, val localeEntryValues: Array<String>)

@Suppress("DEPRECATION")
fun ContextWrapper.wrap(language: String): ContextWrapper {
    val sysLocale: Locale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        this.getSystemLocale()
    } else {
        this.getSystemLocaleLegacy()
    }

    if (language.isNotEmpty() && sysLocale.language != language) {
        val locale = if (language.contains("-")) Locale(language.substringBefore("-"), language.substringAfter("-")) else Locale(language)
        Locale.setDefault(locale)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            this.setSystemLocale(locale)
        } else {
            this.setSystemLocaleLegacy(locale)
        }
    }

    // (the language just set in the shared configuration, or the one there already)
    return ContextWrapper(baseContext.withConfiguration {})
}

/**
 * VLC Redesign: this context with [change] made to its configuration. A copy of the whole configuration given to
 * createConfigurationContext() fixes all of it: a screen that handles its own rotation (the player) was told the
 * orientation and the size it was opened with for ever. Android makes the new context from the activity's
 * configuration and what is given here, not from this context's own changes, so those are given again: the language, its
 * direction and the night mode always, the rest where it isn't the activity's.
 */
fun Context.withConfiguration(change: Configuration.() -> Unit): Context {
    val own = resources.configuration
    // (one that asks for nothing: the activity's own configuration. A new Configuration() as it is means "no override"
    // to Android 11 and earlier: the screen's, not the activity's)
    val base = createConfigurationContext(Configuration().apply { fontScale = 0f }).resources.configuration
    return createConfigurationContext(Configuration().apply {
        // (1 in a new configuration, which is a size chosen; 0: the system's)
        fontScale = if (own.fontScale != base.fontScale) own.fontScale else 0f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) setLocales(own.locales) else @Suppress("DEPRECATION") setLocale(own.locale)
        screenLayout = own.screenLayout and Configuration.SCREENLAYOUT_LAYOUTDIR_MASK
        uiMode = own.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && own.colorMode != base.colorMode) colorMode = own.colorMode
        if (own.densityDpi != base.densityDpi) densityDpi = own.densityDpi
        if (own.orientation != base.orientation) orientation = own.orientation
        if (own.screenWidthDp != base.screenWidthDp) screenWidthDp = own.screenWidthDp
        if (own.screenHeightDp != base.screenHeightDp) screenHeightDp = own.screenHeightDp
        if (own.smallestScreenWidthDp != base.smallestScreenWidthDp) smallestScreenWidthDp = own.smallestScreenWidthDp
        change()
    })
}

@Suppress("DEPRECATION")
fun ContextWrapper.getSystemLocaleLegacy(): Locale = baseContext.resources.configuration.locale

@TargetApi(Build.VERSION_CODES.N)
fun ContextWrapper.getSystemLocale(): Locale = baseContext.resources.configuration.locales[0]

@Suppress("DEPRECATION")
fun Context.getLocaleLanguages(): List<String> {
    val locales = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        val locales = ArrayList<Locale>()
        for (i in 0 until resources.configuration.locales.size()) {
            locales.add(resources.configuration.locales.get(i))
        }
        locales
    } else arrayListOf(resources.configuration.locale)
    return locales.map { it.language }
}

fun ContextWrapper.setSystemLocaleLegacy(locale: Locale) {
    // (its direction with it: only the language left the layout unmirrored)
    baseContext.resources.configuration.setLocale(locale)
}

@TargetApi(Build.VERSION_CODES.N)
fun ContextWrapper.setSystemLocale(locale: Locale) {
    baseContext.resources.configuration.setLocale(locale)
}

fun Context.getContextWithLocale(appLocale: String?): Context {
    appLocale.takeIf { !it.isNullOrEmpty() }?.let {
        return ContextWrapper(this).wrap(it)
    }
    // VLC Redesign: "Device default" after another language: wrap() changed the shared configuration, so put
    // the device's language back (else the app stays in the last language chosen until it restarts)
    ContextWrapper(this).resetToSystemLocale()
    return this
}

/** The configuration of this context's resources back to the device's language, if a chosen one replaced it. */
fun ContextWrapper.resetToSystemLocale() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
    val system = android.content.res.Resources.getSystem().configuration.locales[0] ?: return
    val config = baseContext.resources.configuration
    if (config.locales[0] == system) return
    Locale.setDefault(system)
    config.setLocales(android.os.LocaleList.getDefault().takeIf { it[0] == system } ?: android.os.LocaleList(system))
    @Suppress("DEPRECATION")
    baseContext.resources.updateConfiguration(config, baseContext.resources.displayMetrics)
}

fun String.substrlng(value: Int): String {
    return this.map {
        '$' + ((it + value % 45) - '$' + 45) % 90
    }.joinToString("")
}
/** VLC Redesign: Settings › General › Layout direction (the desktop's): "ltr" or "rtl" over the language's; none = the language's */
const val KEY_RD_LAYOUT_DIRECTION = "rd_layout_direction"

/**
 * VLC Redesign: this context with the layout direction chosen in Settings, when one was chosen (a right-to-left
 * language can stay left to right, as some prefer, and the other way). Only the direction changes, not the language.
 */
fun Context.withRdLayoutDirection(): Context {
    val dir = try {
        Settings.getInstance(this).getString(KEY_RD_LAYOUT_DIRECTION, null)
    } catch (e: Exception) {
        null
    }
    if (dir != "ltr" && dir != "rtl") return this
    val wanted = if (dir == "rtl") android.view.View.LAYOUT_DIRECTION_RTL else android.view.View.LAYOUT_DIRECTION_LTR
    if (resources.configuration.layoutDirection == wanted) return this
    return withConfiguration { setLayoutDirection(if (dir == "rtl") Locale("ar") else Locale.ENGLISH) }
}

/** VLC Redesign: Settings › Interface › Accessibility › Increase text contrast (the desktop's redesign/increase-contrast) */
const val KEY_RD_INCREASE_CONTRAST = "rd_increase_contrast"

/**
 * VLC Redesign: this context with the design's dim texts brighter (dark theme) or darker (light theme), to the
 * 4.5:1 of WCAG AA on every panel, when "Increase text contrast" is on, as the desktop's (VLCStyle.color):
 * the colours of values-highdr/redesign_contrast.xml. Android picks them itself as those of a screen in HDR mode,
 * a resource qualifier nothing else of the app uses, so every text, hint and icon drawn with them follows, from the
 * layouts and from the code alike. A screen that is HDR (most flagship phones) is told it is not while the setting
 * is off, so the design's own colours stay. Android 8 and later (the qualifier's).
 */
fun Context.withRdContrast(): Context {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return this
    val on = try {
        Settings.getInstance(this).getBoolean(KEY_RD_INCREASE_CONTRAST, false)
    } catch (e: Exception) {
        false
    }
    val mask = android.content.res.Configuration.COLOR_MODE_HDR_MASK
    val wanted = if (on) android.content.res.Configuration.COLOR_MODE_HDR_YES else android.content.res.Configuration.COLOR_MODE_HDR_NO
    if (resources.configuration.colorMode and mask == wanted) return this
    return withConfiguration { colorMode = (colorMode and mask.inv()) or wanted }
}

/** VLC Redesign: the settings that change how every screen is drawn: the layout direction and the text contrast */
fun Context.withRdOverrides(): Context = withRdLayoutDirection().withRdContrast()
