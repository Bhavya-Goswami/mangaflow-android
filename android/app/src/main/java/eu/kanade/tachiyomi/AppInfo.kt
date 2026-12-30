package eu.kanade.tachiyomi

/**
 * Host app version, exposed for extensions that build User-Agent strings.
 * @since extension-lib 1.3
 *
 * Values mirror android/app/build.gradle (versionCode 2 / versionName
 * "2.0") at stub-writing time and will drift if bumps forget this file —
 * extensions must not depend on the exact values (upstream warns likewise).
 */
object AppInfo {
    fun getVersionCode(): Int = 2

    fun getVersionName(): String = "2.0"
}
