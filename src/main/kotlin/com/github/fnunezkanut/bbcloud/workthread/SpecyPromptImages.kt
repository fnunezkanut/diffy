package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.kiro.acp.AcpPromptImage
import com.intellij.openapi.diagnostic.logger
import java.io.IOException
import java.nio.file.Path
import java.util.Base64

/** Picks the attached images Diffy sends inline in `session/prompt`; the rest reach kiro-cli by path only. */
object SpecyPromptImages {
    private val LOG = logger<SpecyPromptImages>()

    /**
     * The images of [attachments], in order, as image blocks. Empty when [enabled] is false (kiro-cli takes no images). An
     * image over [SpecyPromptAttachmentPolicy.MAX_INLINE_IMAGE_BYTES], one that would pass
     * [SpecyPromptAttachmentPolicy.MAX_INLINE_TOTAL_BYTES] and one that cannot be read are left out.
     */
    fun inline(attachments: List<SpecyPromptAttachment>, enabled: Boolean, size: (Path) -> Long, read: (Path) -> ByteArray): List<AcpPromptImage> {
        if (!enabled) {
            return emptyList()
        }
        val images = mutableListOf<AcpPromptImage>()
        var total = 0L
        for (attachment in attachments) {
            val mimeType = attachment.mimeType ?: continue
            try {
                val bytes = size(attachment.path)
                if (bytes > SpecyPromptAttachmentPolicy.MAX_INLINE_IMAGE_BYTES || total + bytes > SpecyPromptAttachmentPolicy.MAX_INLINE_TOTAL_BYTES) {
                    LOG.info("Sending a prompt image by path only: it is larger than the inline limit")
                    continue
                }
                val data = read(attachment.path)
                total += data.size
                images.add(
                    AcpPromptImage(
                        mimeType = mimeType,
                        base64Data = Base64.getEncoder().encodeToString(data),
                        uri = attachment.path.toUri().toString()
                    )
                )
            } catch (e: IOException) {
                LOG.info("Sending a prompt image by path only: it could not be read", e)
            }
        }
        return images
    }
}