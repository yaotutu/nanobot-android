package com.nanobot.android.feature.chat

import com.nanobot.android.feature.chat.media.AttachmentPolicyLimits
import com.nanobot.android.feature.chat.media.canonicalDocumentMime
import com.nanobot.android.feature.chat.media.canonicalVideoMime
import com.nanobot.android.feature.chat.media.decodedBase64Bytes
import com.nanobot.android.feature.chat.media.ingressLimits
import com.nanobot.android.feature.chat.media.positiveLimit
import com.nanobot.android.feature.chat.media.sniffImageMime
import com.nanobot.android.feature.chat.media.validateEncodedAttachmentMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentPolicyTest {
    @Test
    fun `normalizes supported document MIME types by extension`() {
        assertEquals("text/markdown", canonicalDocumentMime("README.MD", "application/octet-stream"))
        assertEquals("application/json", canonicalDocumentMime("payload.unknown", "application/json; charset=utf-8"))
        assertNull(canonicalDocumentMime("payload.bin", "application/octet-stream"))
    }

    @Test
    fun `normalizes only supported MP4 video attachments`() {
        assertEquals("video/mp4", canonicalVideoMime("clip.MP4", "application/octet-stream"))
        assertEquals("video/mp4", canonicalVideoMime("clip.bin", "video/mp4; charset=binary"))
        assertNull(canonicalVideoMime("voice.m4a", "audio/mp4"))
    }

    @Test
    fun `sniffs supported image signatures`() {
        assertEquals("image/jpeg", sniffImageMime(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte())))
        assertEquals("image/gif", sniffImageMime(byteArrayOf(0x47, 0x49, 0x46, 0x38, 0x39, 0x61)))
        assertNull(sniffImageMime(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun `calculates encoded sizes and safe ingress defaults`() {
        assertEquals(3L, decodedBase64Bytes("YWJj"))
        assertEquals(1L, decodedBase64Bytes("YQ=="))
        assertEquals(12L, positiveLimit(-1, 12))
        val limits = ingressLimits(null)
        assertTrue(limits.maxCount > 0)
    }
    @Test
    fun `rejects empty per-file and total overflow in stable order`() {
        val limits = AttachmentPolicyLimits(
            maxCount = 2,
            maxFileBytes = 10,
            maxTotalBytes = 16,
        )
        assertEquals("empty_file", validateEncodedAttachmentMetrics(0, 0, 0, limits))
        assertEquals("too_large", validateEncodedAttachmentMetrics(0, 0, 11, limits))
        assertEquals("total_too_large", validateEncodedAttachmentMetrics(1, 10, 7, limits))
        assertNull(validateEncodedAttachmentMetrics(1, 5, 5, limits))
        assertEquals("too_many_attachments", validateEncodedAttachmentMetrics(2, 0, 1, limits))
    }

    @Test
    fun `rejects image signatures that do not match supported formats`() {
        assertNull(sniffImageMime("not an image".encodeToByteArray()))
        assertNull(sniffImageMime(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47)))
    }
}
