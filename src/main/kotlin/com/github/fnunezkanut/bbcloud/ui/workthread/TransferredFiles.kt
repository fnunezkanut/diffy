package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.workthread.SpecyPromptAttachmentStore
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.io.FileUtil
import java.awt.Image
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.nio.file.Path
import javax.imageio.ImageIO

/** Reads the files a drop or a paste carries into the Specy prompt. */
internal object TransferredFiles {
    private val LOG = logger<TransferredFiles>()

    /** Whether [transferable] carries a file list or an image. */
    fun canAccept(transferable: Transferable): Boolean {
        return transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor) || transferable.isDataFlavorSupported(DataFlavor.imageFlavor)
    }

    /**
     * The files of [transferable]: its file list, else its image written by [writeImage] (null when it could not be
     * written), else nothing.
     */
    fun paths(transferable: Transferable, writeImage: (Image) -> Path? = ::writeTempPng): List<Path> {
        try {
            if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                val files = transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*> ?: return emptyList()
                return files.filterIsInstance<File>().map { file -> file.toPath() }
            }
            if (transferable.isDataFlavorSupported(DataFlavor.imageFlavor)) {
                val image = transferable.getTransferData(DataFlavor.imageFlavor) as? Image ?: return emptyList()
                return listOfNotNull(writeImage(image))
            }
        } catch (e: UnsupportedFlavorException) {
            LOG.debug("The transferred data could not be read", e)
        } catch (e: IOException) {
            LOG.debug("The transferred data could not be read", e)
        }
        return emptyList()
    }

    /** Writes [image] as a PNG into a temporary file outside the project; null when that fails. */
    fun writeTempPng(image: Image): Path? {
        val width = image.getWidth(null)
        val height = image.getHeight(null)
        if (width <= 0 || height <= 0) {
            return null
        }
        return try {
            val buffered = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
            val graphics = buffered.createGraphics()
            graphics.drawImage(image, 0, 0, null)
            graphics.dispose()
            val file = FileUtil.createTempFile(SpecyPromptAttachmentStore.DROP_TEMP_PREFIX, ".png", true)
            ImageIO.write(buffered, "png", file)
            file.toPath()
        } catch (e: IOException) {
            LOG.debug("Could not write the transferred image", e)
            null
        }
    }
}