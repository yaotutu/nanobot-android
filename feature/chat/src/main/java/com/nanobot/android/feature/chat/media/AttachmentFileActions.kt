package com.nanobot.android.feature.chat.media

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import com.nanobot.android.core.model.UiMediaAttachment

/** 文件附件的通用下载入口。类型适配层不直接把 Gateway URL 交给外部应用。 */
internal object AttachmentFileActions {
    sealed interface Result {
        data class Queued(val requestId: Long) : Result
        data object Unavailable : Result
        data object Failed : Result
    }

    fun enqueueDownload(context: Context, attachment: UiMediaAttachment, resolvedUrl: String?): Result {
        val url = resolvedUrl?.trim().orEmpty()
        if (url.isBlank()) return Result.Unavailable
        return runCatching {
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(attachment.name?.takeIf(String::isNotBlank) ?: "attachment")
                .setDescription(attachment.mime ?: "application/octet-stream")
                .setMimeType(attachment.mime ?: "application/octet-stream")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                // 使用应用专属 Downloads 目录，避免直接暴露文件路径；完成后系统仍可通过通知打开文件。
                .setDestinationInExternalFilesDir(
                    context,
                    Environment.DIRECTORY_DOWNLOADS,
                    safeFileName(attachment.name),
                )
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            Result.Queued(manager.enqueue(request))
        }.getOrElse { Result.Failed }
    }

    private fun safeFileName(name: String?): String {
        val value = name?.trim().orEmpty().ifBlank { "attachment" }
        return value.replace(Regex("[/\\\\\\u0000-\\u001F]"), "_").take(180)
            .ifBlank { "attachment" }
    }
}
