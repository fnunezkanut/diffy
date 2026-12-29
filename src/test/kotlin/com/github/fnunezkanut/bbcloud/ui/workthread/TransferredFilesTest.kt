package com.github.fnunezkanut.bbcloud.ui.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Path

@Tag("unit")
class TransferredFilesTest {
    private class FakeTransferable(private val data: Map<DataFlavor, Any>) : Transferable {
        override fun getTransferDataFlavors(): Array<DataFlavor> {
            return data.keys.toTypedArray()
        }

        override fun isDataFlavorSupported(flavor: DataFlavor): Boolean {
            return flavor in data
        }

        override fun getTransferData(flavor: DataFlavor): Any {
            return data[flavor] ?: throw UnsupportedFlavorException(flavor)
        }
    }

    @Test
    fun `paths - should return the files of a file list`() {
        // GIVEN
        val transferable = FakeTransferable(mapOf(DataFlavor.javaFileListFlavor to listOf(File("/tmp/a.png"), File("/tmp/b.txt"))))

        // WHEN
        val paths = TransferredFiles.paths(transferable = transferable, writeImage = { null })

        // THEN
        assertSoftly {
            paths shouldBe listOf(Path.of("/tmp/a.png"), Path.of("/tmp/b.txt"))
            TransferredFiles.canAccept(transferable = transferable) shouldBe true
        }
    }

    @Test
    fun `paths - should write image data through writeImage`() {
        // GIVEN
        val transferable = FakeTransferable(mapOf(DataFlavor.imageFlavor to BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB)))

        // WHEN
        val paths = TransferredFiles.paths(transferable = transferable, writeImage = { Path.of("/tmp/diffy-specy-1.png") })

        // THEN
        paths shouldBe listOf(Path.of("/tmp/diffy-specy-1.png"))
    }

    @Test
    fun `paths - should return nothing for text only and for unreadable data`() {
        // GIVEN
        val text = FakeTransferable(mapOf(DataFlavor.stringFlavor to "hello"))
        val broken = object : Transferable {
            override fun getTransferDataFlavors(): Array<DataFlavor> {
                return arrayOf(DataFlavor.javaFileListFlavor)
            }

            override fun isDataFlavorSupported(flavor: DataFlavor): Boolean {
                return flavor == DataFlavor.javaFileListFlavor
            }

            override fun getTransferData(flavor: DataFlavor): Any {
                throw UnsupportedFlavorException(flavor)
            }
        }

        // WHEN
        val fromText = TransferredFiles.paths(transferable = text, writeImage = { null })
        val fromBroken = TransferredFiles.paths(transferable = broken, writeImage = { null })

        // THEN
        assertSoftly {
            fromText shouldBe emptyList()
            fromBroken shouldBe emptyList()
            TransferredFiles.canAccept(transferable = text) shouldBe false
        }
    }
}