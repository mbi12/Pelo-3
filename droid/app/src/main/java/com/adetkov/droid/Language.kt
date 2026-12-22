package com.adetkov.droid

import android.app.LocaleConfig
import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * Droid's language: Android's own per-app language (Settings → Apps → Droid → Language holds the same choice), which
 * Android keeps and applies itself. Until the owner picks one, Droid follows the phone, in a language it has.
 */
object Language {
    /** The languages Droid has (res/values-*, which the build lists in its locale config), with their [name]s, by name. */
    fun all(ctx: Context): List<Pair<Locale, String>> {
        // LocaleConfig is Android 13+ (API 33); below it, the res/values-* folders are the list.
        val locales = if (android.os.Build.VERSION.SDK_INT >= 33) {
            val list = LocaleConfig(ctx).supportedLocales ?: return listOf(Locale.ENGLISH to name(Locale.ENGLISH))
            (0 until list.size()).map { list[it] }.filter { it.country !in setOf("XA", "XB") }  // not Android's test languages (English XA, AR XB)
        } else {
            FALLBACK_LOCALES
        }
        return locales.map { it to name(it) }
            .sortedWith(compareBy(java.text.Collator.getInstance(Locale.ROOT)) { it.second })
    }

    /** The language Droid shows now ([Strings.app]'s where no Context is at hand). */
    fun current(ctx: Context = Strings.app): Locale = ctx.resources.configuration.locales[0]

    /** Whether Droid is in English. */
    fun english(ctx: Context = Strings.app) = current(ctx).language == "en"

    /** [l]'s name in English ("German"), as the agent and Qwen3-ASR are told it. */
    fun englishName(l: Locale = current()): String = l.getDisplayLanguage(Locale.ENGLISH).ifEmpty { "English" }

    /** [l]'s name in itself ("Deutsch", "日本語"). */
    fun name(l: Locale): String = l.getDisplayLanguage(l).replaceFirstChar { it.titlecase(l) }

    /**
     * Switches Droid to [l]; Android redraws its screens in it. Speech-to-text loads again, told the new language (a
     * language with a model of its own downloads it in Setup).
     */
    fun set(ctx: Context, l: Locale) {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            ctx.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList(l)
        } else {
            // No per-app locales before Android 13: retune the configuration (the activity recreates on it).
            @Suppress("DEPRECATION")
            ctx.resources.updateConfiguration(
                android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(l) },
                ctx.resources.displayMetrics)
            Locale.setDefault(l)
        }
        (ctx.applicationContext as DroidApp).speech.release()
    }
}

/** The res/values-* folders, for phones below Android 13, which have no locale config to read. */
private val FALLBACK_LOCALES = listOf(
    Locale.ENGLISH, Locale.GERMAN, Locale("es"), Locale.FRENCH, Locale("hi"), Locale("in"), Locale.ITALIAN,
    Locale.JAPANESE, Locale.KOREAN, Locale("nl"), Locale("pl"), Locale("pt"), Locale("ru"), Locale("uk"),
    Locale("zh", "CN"),
)

/** The languages to pick from, each in its own words, the one Droid is in ticked. */
@Composable
fun LanguageSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val now = Language.current(ctx).language
    val all = remember { Language.all(ctx) }
    ActionSheet(onDismiss, title = stringResource(R.string.settings_language_title)) { close ->
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            all.forEachIndexed { i, (l, name) ->
                KitRow(name, Modifier.testTag("language_${l.toLanguageTag()}"), line = i > 0, onClick = { close(); Language.set(ctx, l) }) {
                    if (l.language == now) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = P.text)
                }
            }
        }
    }
}
