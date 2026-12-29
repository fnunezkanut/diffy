package com.github.fnunezkanut.bbcloud.workthread

import java.nio.file.Path

/**
 * A file the user attached to one Specy prompt. [path] is absolute and normalized; [mimeType] is set only for images
 * kiro-cli can take inline.
 */
data class SpecyPromptAttachment(val path: Path, val displayName: String, val mimeType: String?) {
    val isImage: Boolean
        get() = mimeType != null
}