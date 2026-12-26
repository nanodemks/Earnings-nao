package az.pdr.earning

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.text.font.FontFamily
import java.io.File

/**
 * Copies user-selected .ttf/.otf font files safely into internal storage (zero storage permissions),
 * validates them via Typeface.createFromFile, and exposes a safe Compose FontFamily.
 */
object CustomFontManager {
    private const val FILE_NAME = "custom_font.ttf"
    private const val MAX_BYTES = 15L * 1024L * 1024L // 15 MB safety cap

    private fun fontFile(context: Context): File = File(context.applicationContext.filesDir, FILE_NAME)

    fun loadDisplayName(context: Context): String =
        context.applicationContext
            .getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            .getString("custom_font_name", "")
            .orEmpty()

    fun loadFontFamily(context: Context): FontFamily? {
        val file = fontFile(context)
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching {
            val tf = Typeface.createFromFile(file)
            FontFamily(tf)
        }.onFailure {
            ErrorLog.record(context, "CustomFont", it)
        }.getOrNull()
    }

    /**
     * Validates and saves the font from the system OpenDocument URI.
     * Returns the display name on success.
     */
    fun importFont(context: Context, uri: Uri): Result<String> = runCatching {
        val appContext = context.applicationContext
        val resolver = appContext.contentResolver
        var displayName = "خط مخصص"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nIdx >= 0 && !c.isNull(nIdx)) {
                    displayName = c.getString(nIdx).orEmpty().ifBlank { displayName }
                }
                val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (sIdx >= 0 && !c.isNull(sIdx)) {
                    val size = c.getLong(sIdx)
                    if (size > MAX_BYTES) error("حجم ملف الخط كبير جداً (الحد الأقصى 15 MB)")
                }
            }
        }

        val temp = File(appContext.filesDir, "$FILE_NAME.tmp")
        try {
            resolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_BYTES) error("حجم ملف الخط كبير جداً (الحد الأقصى 15 MB)")
                        output.write(buffer, 0, read)
                    }
                    if (total < 1024L) error("ملف الخط فارغ أو غير صالح")
                }
            } ?: error("تعذر فتح ملف الخط")

            // Validate typeface parses cleanly before replacing active font
            val tf = runCatching { Typeface.createFromFile(temp) }.getOrNull()
                ?: error("صيغة الخط غير مدعومة. اختر ملف TTF أو OTF صالح")
            if (tf == Typeface.DEFAULT) {
                error("تعذر قراءة ملف الخط. اختر ملف TTF أو OTF آخر")
            }

            val dest = fontFile(appContext)
            if (dest.exists()) dest.delete()
            if (!temp.renameTo(dest)) {
                temp.copyTo(dest, overwrite = true)
                temp.delete()
            }

            appContext.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString("custom_font_name", displayName.take(64))
                .apply()

            displayName.take(64)
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    fun clearFont(context: Context) {
        val appContext = context.applicationContext
        runCatching {
            val dest = fontFile(appContext)
            if (dest.exists()) dest.delete()
            appContext.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                .edit()
                .remove("custom_font_name")
                .apply()
        }
    }
}
