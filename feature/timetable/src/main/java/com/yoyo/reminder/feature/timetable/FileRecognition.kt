package com.yoyo.reminder.feature.timetable

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Base64
import com.yoyo.reminder.core.data.ai.AiException
import com.yoyo.reminder.core.domain.importing.edu.AiPrompts
import com.yoyo.reminder.core.domain.importing.files.FileKind
import com.yoyo.reminder.core.domain.importing.files.FileText
import com.yoyo.reminder.core.domain.importing.files.FileTextException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

private const val MAX_IMAGE_SIDE = 2048
private const val JPEG_QUALITY = 85
private const val MAX_FILE_BYTES = 20 * 1024 * 1024
private const val MAX_PDF_PAGES = 6

/** MIME types offered by the file picker of AI 识别文件. */
internal val AI_FILE_TYPES =
    arrayOf(
        "application/pdf",
        "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "text/*",
        "image/*",
        "application/octet-stream",
    )

/** What one recognition request sends: a source label, the user text and any page pictures. */
internal data class AiInput(val source: String, val text: String, val images: List<String> = emptyList())

/** Scales a picture down (long side ≤ [MAX_IMAGE_SIDE]) and encodes it as Base64 JPEG for the vision model. */
internal fun jpegBase64(bytes: ByteArray): String? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_IMAGE_SIDE) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    return bitmap.toJpegBase64()
}

private fun Bitmap.toJpegBase64(): String {
    val out = ByteArrayOutputStream()
    compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
    recycle()
    return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}

/**
 * Reads a picked file for AI recognition: PDF pages are rendered to pictures (first [MAX_PDF_PAGES]), pictures
 * are scaled, and Excel / Word / CSV / HTML / text files are turned into text on the device.
 */
internal suspend fun readForAi(
    context: Context,
    uri: Uri,
    name: String,
): AiInput =
    withContext(Dispatchers.IO) {
        val bytes =
            try {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (e: IOException) {
                throw AiException("文件读取失败：${e.message}", e)
            } ?: throw AiException("文件读取失败")
        if (bytes.size > MAX_FILE_BYTES) throw AiException("文件超过 20 MB，请只导出课表部分后再试")
        try {
            when (val kind = FileText.kind(name, bytes)) {
                FileKind.PDF -> pdfInput(context, name, bytes)
                FileKind.IMAGE -> imageInput(name, bytes)
                FileKind.UNSUPPORTED -> throw AiException("暂不支持这种文件。支持 PDF、Excel（xls/xlsx）、Word（docx）、CSV、TXT、HTML 和图片")
                else -> AiInput("${kind.name} 文件 $name", FileText.extract(kind, bytes, AiPrompts.MAX_PAGE_CHARS))
            }
        } catch (e: FileTextException) {
            throw AiException(e.message.orEmpty(), e)
        }
    }

private fun imageInput(
    name: String,
    bytes: ByteArray,
): AiInput = AiInput("图片 $name", "请识别图片中的课程表。", listOf(jpegBase64(bytes) ?: throw AiException("图片读取失败，请换一张")))

private fun pdfInput(
    context: Context,
    name: String,
    bytes: ByteArray,
): AiInput {
    val (pages, total) = renderPdf(context, bytes)
    if (pages.isEmpty()) throw AiException("PDF 没有页面")
    val more = if (total > MAX_PDF_PAGES) "（共 $total 页，只发送了前 $MAX_PDF_PAGES 页）" else ""
    return AiInput("PDF 文件 $name", "请识别这份 PDF 中的课程表，图片按顺序是第 1-${pages.size} 页$more。", pages)
}

/** The first [MAX_PDF_PAGES] pages as JPEG Base64, and the page count. PdfRenderer needs a file, so a temp copy. */
private fun renderPdf(
    context: Context,
    bytes: ByteArray,
): Pair<List<String>, Int> {
    val file = File.createTempFile("ai-import", ".pdf", context.cacheDir)
    return try {
        file.writeBytes(bytes)
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                (0 until minOf(pdf.pageCount, MAX_PDF_PAGES)).map { pdf.openPage(it).use(::renderPage) } to pdf.pageCount
            }
        }
    } catch (e: SecurityException) {
        throw AiException("PDF 有密码保护，请先取消密码", e)
    } catch (e: IOException) {
        throw AiException("PDF 无法打开：${e.message}", e)
    } finally {
        file.delete()
    }
}

/** One page on white, scaled so its long side is [MAX_IMAGE_SIDE] pixels. */
private fun renderPage(page: PdfRenderer.Page): String {
    val scale = MAX_IMAGE_SIDE.toFloat() / maxOf(page.width, page.height)
    val width = (page.width * scale).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(width, (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.WHITE)
    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
    return bitmap.toJpegBase64()
}

/** Recognises a file picked on the import page; returns the error to show, or null after [onDone]. */
internal suspend fun recognizeFile(
    vm: ImportViewModel,
    readForAi: suspend () -> AiInput,
    label: String,
    onDone: () -> Unit,
): String? =
    try {
        val input = readForAi()
        vm.recognize(label, input.source, input.text, input.images)
        onDone()
        null
    } catch (e: AiException) {
        e.message
    }
