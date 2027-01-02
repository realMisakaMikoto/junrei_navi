package cn.anitabi.navigator.ui.journal

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.data.journal.FrameFile
import cn.anitabi.navigator.data.journal.JournalNote
import cn.anitabi.navigator.data.journal.Visit
import cn.anitabi.navigator.data.journal.copyPhoto
import cn.anitabi.navigator.data.journal.saveNote
import cn.anitabi.navigator.ui.design.*
import coil3.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Owned by the page, including while another sheet is choosing a scene or the screen rotates. */
internal class PendingPhoto {
    var file by mutableStateOf<File?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private var discarded = false

    fun replace(next: File?) {
        file?.delete()
        file = next
    }

    fun discard() {
        discarded = true
        // A copy or save in progress still owns the file until its finally block.
        if (!busy) replace(null)
    }

    fun run(book: Book, page: Page, error: String, action: suspend () -> Unit) {
        if (busy || discarded || book.active !== page) return
        busy = true
        book.pages.message = null
        book.pages.work.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (book.active === page) book.pages.message = error
            } finally {
                busy = false
                if (discarded) replace(null)
            }
        }
    }

    fun save(book: Book, page: Page.Editor, write: suspend (File?) -> Visit?) {
        val closeBook = page.exit == EditorExit.CLOSE
        page.exit = null
        run(book, page, "未能保存，请检查照片和本机剩余空间后重试。") {
            val saved = write(file)
            replace(null)
            if (book.active === page) book.recordSaved(saved.takeIf { page is Page.Write && page.route != null }, closeBook = closeBook)
        }
    }
}

internal fun Page.clearAttachment() {
    when (this) {
        is Page.Editor -> attachment.discard()
        is Page.Album -> attachment.discard()
        is Page.Camera -> capture.discard()
        else -> Unit
    }
}

@Composable
internal fun JournalPhoto(
    book: Book,
    file: FrameFile,
    description: String,
    modifier: Modifier,
    scale: ContentScale = ContentScale.Crop,
) {
    AsyncImage(book.store.media(file), description, modifier, contentScale = scale)
}

@Composable
internal fun PhotoPicker(book: Book, page: Page, attachment: PendingPhoto, previous: FrameFile? = null) {
    val preview = Modifier.fillMaxWidth().heightIn(max = 208.dp).clip(Shapes.card)
    if (previous != null) {
        JournalPhoto(book, previous, "原有配图", preview, ContentScale.Fit)
        return
    }
    val context = LocalContext.current.applicationContext
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val error = if (page is Page.Album) "未能添加照片，请检查图片格式和剩余空间。" else "照片无法读取，请重新选择。"
            attachment.run(book, page, error) {
                val copy = copyPhoto(context, uri)
                attachment.replace(copy)
                if (page is Page.Album && book.active === page) {
                    try {
                        val addedId = book.store.saveNote(JournalNote(), copy).id
                        if (book.active === page) {
                            book.pages.feedback = BookFeedback("已加入旅途随拍", "查看") { open(Page.ReadNote(addedId)) }
                        }
                    } finally {
                        attachment.replace(null)
                    }
                }
            }
        }
    }
    val file = attachment.file
    if (file != null && page !is Page.Album) {
        AsyncImage(file, "待保存的配图", preview, contentScale = ContentScale.Fit)
    }
    val add = {
        try {
            picker.launch("image/*")
        } catch (_: android.content.ActivityNotFoundException) {
            book.pages.message = "找不到可以选择照片的应用。"
        }
    }
    val button = Modifier.testTag("journal_attach_photo")
    if (page is Page.Album) InkButton("添加照片", add, button.fillMaxWidth(), enabled = !attachment.busy, icon = Icons.Rounded.AddPhotoAlternate)
    else OutlineButton(if (file == null) "添加照片" else "更换照片", add, button, enabled = !attachment.busy, icon = Icons.Rounded.AddPhotoAlternate)
    if (file != null && page !is Page.Album) {
        TextAction("移除配图", { attachment.replace(null) }, enabled = !attachment.busy)
    }
}
