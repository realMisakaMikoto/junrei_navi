package cn.anitabi.navigator.ui.journal

import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.data.journal.FrameFile
import cn.anitabi.navigator.data.journal.PHOTO_ALBUM
import cn.anitabi.navigator.data.journal.exportPhoto
import cn.anitabi.navigator.data.journal.photoExportName
import cn.anitabi.navigator.ui.design.OutlineButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Both the review and full-screen viewer export the original bytes, never the cropped preview. */
@Composable
internal fun ExportPhotoAction(book: Book, frame: FrameFile, modifier: Modifier = Modifier) {
    val app = LocalContext.current.applicationContext
    val busy = book.pages.exporting
    val direct = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    fun feedback(text: String) = Toast.makeText(app, text, Toast.LENGTH_LONG).show()
    fun export(target: Uri?) {
        if (frame.name in busy) return
        busy.add(frame.name)
        book.pages.work.launch {
            try {
                book.store.exportPhoto(app, frame, target)
                feedback(if (target == null) "已保存到手机相册 · $PHOTO_ALBUM" else "照片已保存到所选位置")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                feedback("照片未能导出，请检查原图和剩余空间。手帳中的记录已保留。")
            } finally {
                busy.remove(frame.name)
            }
        }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(frame.mime)) { uri ->
        if (uri != null) export(uri)
    }
    val label = if (direct) "保存到手机相册" else "另存到手机"
    OutlineButton(if (frame.name in busy) "正在保存" else label, {
        if (direct) export(null)
        else runCatching { create.launch(photoExportName(frame.mime)) }.onFailure { feedback("无法打开保存位置选择器。") }
    }, modifier.testTag("export_${frame.name}"), enabled = frame.name !in busy, icon = Icons.Rounded.Download)
}
