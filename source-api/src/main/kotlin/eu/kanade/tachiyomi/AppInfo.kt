package eu.kanade.tachiyomi

/**
 * Lets sources ask which app they run in. Sources look this up by name.
 */
@Suppress("UNUSED")
object AppInfo {
    private var versionCode = 0
    private var versionName = ""

    /** Called once by the app at start. */
    fun init(code: Int, name: String) {
        versionCode = code
        versionName = name
    }

    /** @since extension-lib 1.3 */
    fun getVersionCode(): Int = versionCode

    /** @since extension-lib 1.3 */
    fun getVersionName(): String = versionName

    /** @since extension-lib 1.5 */
    fun getSupportedImageMimeTypes(): List<String> =
        listOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/heif")
}
