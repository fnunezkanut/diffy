@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.main

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.input.setTextAndSelectAll
import androidx.compose.ui.text.TextRange
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageRejection
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageUploadResult
import com.github.fnunezkanut.bbcloud.bitbucket.DownloadFailureReason
import com.github.fnunezkanut.bbcloud.bitbucket.MentionCandidate
import com.github.fnunezkanut.bbcloud.bitbucket.MentionCandidateTier
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class CommentComposerViewModelTest {
    @Nested
    inner class ApplyCommentMarkdownStyleTests {
        @Test
        fun `bold - should wrap the selected text`() {
            // GIVEN
            val text = "hello world"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 6,
                selectionEnd = 11,
                style = CommentMarkdownStyle.Bold
            )

            // THEN
            assertSoftly {
                result.text shouldBe "hello **world**"
                result.selectionStart shouldBe 6
                result.selectionEnd shouldBe 15
            }
        }

        @Test
        fun `bold - should insert the markers and place the caret between them when nothing is selected`() {
            // GIVEN
            val text = "hello"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 5,
                selectionEnd = 5,
                style = CommentMarkdownStyle.Bold
            )

            // THEN
            assertSoftly {
                result.text shouldBe "hello****"
                result.selectionStart shouldBe 7
                result.selectionEnd shouldBe 7
            }
        }

        @Test
        fun `italic - should wrap the selected text`() {
            // GIVEN
            val text = "hello world"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 0,
                selectionEnd = 5,
                style = CommentMarkdownStyle.Italic
            )

            // THEN
            result.text shouldBe "_hello_ world"
        }

        @Test
        fun `strikethrough - should wrap the selected text`() {
            // GIVEN
            val text = "hello"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 0,
                selectionEnd = 5,
                style = CommentMarkdownStyle.Strikethrough
            )

            // THEN
            result.text shouldBe "~~hello~~"
        }

        @Test
        fun `inline code - should wrap the selected text`() {
            // GIVEN
            val text = "hello"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 0,
                selectionEnd = 5,
                style = CommentMarkdownStyle.InlineCode
            )

            // THEN
            result.text shouldBe "`hello`"
        }

        @Test
        fun `link - should insert an empty pair of parentheses with the caret inside`() {
            // GIVEN
            val text = "see "

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 4,
                selectionEnd = 4,
                style = CommentMarkdownStyle.Link
            )

            // THEN
            assertSoftly {
                result.text shouldBe "see []()"
                result.selectionStart shouldBe 7
                result.selectionEnd shouldBe 7
            }
        }

        @Test
        fun `link - should keep the selected text as the label`() {
            // GIVEN
            val text = "see docs"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 4,
                selectionEnd = 8,
                style = CommentMarkdownStyle.Link
            )

            // THEN
            result.text shouldBe "see [docs]()"
        }

        @Test
        fun `list - should prefix every selected line`() {
            // GIVEN
            val text = "one\ntwo"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 0,
                selectionEnd = 7,
                style = CommentMarkdownStyle.UnorderedList
            )

            // THEN
            result.text shouldBe "- one\n- two"
        }

        @Test
        fun `header - should prefix every selected line`() {
            // GIVEN
            val text = "Title"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 0,
                selectionEnd = 5,
                style = CommentMarkdownStyle.Header
            )

            // THEN
            result.text shouldBe "# Title"
        }

        @Test
        fun `blockquote - should prefix every selected line`() {
            // GIVEN
            val text = "one\ntwo"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 0,
                selectionEnd = 7,
                style = CommentMarkdownStyle.Blockquote
            )

            // THEN
            result.text shouldBe "> one\n> two"
        }

        @Test
        fun `list - should not stack the marker on a line that already carries it`() {
            // GIVEN
            val text = "- one"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 0,
                selectionEnd = 5,
                style = CommentMarkdownStyle.UnorderedList
            )

            // THEN
            result.text shouldBe "- one"
        }

        @Test
        fun `list - should move the caret along with the inserted marker`() {
            // GIVEN the selection starts at the first character of the second line
            val text = "one\ntwo"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 4,
                selectionEnd = 7,
                style = CommentMarkdownStyle.UnorderedList
            )

            // THEN only the selected line grows, and the caret follows its text
            assertSoftly {
                result.text shouldBe "one\n- two"
                result.selectionStart shouldBe 6
                result.selectionEnd shouldBe 9
            }
        }

        @Test
        fun `bold - should clamp a selection that points outside the draft`() {
            // GIVEN
            val text = "hello"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 2,
                selectionEnd = 99,
                style = CommentMarkdownStyle.Bold
            )

            // THEN
            result.text shouldBe "he**llo**"
        }
    }

    @Nested
    inner class OrderedListTests {
        @Test
        fun `ordered list - should number the selected line`() {
            // GIVEN
            val text = "line"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 0,
                selectionEnd = 4,
                style = CommentMarkdownStyle.OrderedList
            )

            // THEN the caret ends up behind the number of the line
            assertSoftly {
                result.text shouldBe "1. line"
                result.selectionStart shouldBe 3
                result.selectionEnd shouldBe 7
            }
        }

        @Test
        fun `ordered list - should number every selected line`() {
            // GIVEN
            val text = "one\ntwo\nthree"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 0,
                selectionEnd = 13,
                style = CommentMarkdownStyle.OrderedList
            )

            // THEN
            assertSoftly {
                result.text shouldBe "1. one\n2. two\n3. three"
                result.selectionStart shouldBe 3
                result.selectionEnd shouldBe 22
            }
        }

        @Test
        fun `ordered list - should not stack the number on a line that already carries it`() {
            // GIVEN
            val text = "1. one"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 0,
                selectionEnd = 6,
                style = CommentMarkdownStyle.OrderedList
            )

            // THEN
            assertSoftly {
                result.text shouldBe "1. one"
                result.selectionStart shouldBe 0
                result.selectionEnd shouldBe 6
            }
        }

        @Test
        fun `ordered list - should move the caret along with the wider number of the tenth line`() {
            // GIVEN the numbers of the lines grow, so the tenth line carries a wider number
            val text = "a\nb\nc\nd\ne\nf\ng\nh\ni\nj"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 0,
                selectionEnd = 19,
                style = CommentMarkdownStyle.OrderedList
            )

            // THEN the caret follows the text, even though the numbers are not of the same length
            assertSoftly {
                result.text shouldBe "1. a\n2. b\n3. c\n4. d\n5. e\n6. f\n7. g\n8. h\n9. i\n10. j"
                result.selectionStart shouldBe 3
                result.selectionEnd shouldBe 50
            }
        }

        @Test
        fun `ordered list - should move the caret along with the number of the line it sits on`() {
            // GIVEN the caret sits on the last line, which is the first line the selection touches
            val text = "one\ntwo"

            // WHEN
            val result = applyCommentMarkdownStyle(
                text = text,
                selectionStart = 7,
                selectionEnd = 7,
                style = CommentMarkdownStyle.OrderedList
            )

            // THEN only the selected line grows, and the caret follows its text
            assertSoftly {
                result.text shouldBe "one\n1. two"
                result.selectionStart shouldBe 10
                result.selectionEnd shouldBe 10
            }
        }
    }

    @Nested
    inner class PreviewTests {
        @Test
        fun `emptyPreviewMessage - should show the empty notice for a blank draft`() {
            // WHEN
            val message = emptyPreviewMessage(draft = "   ")

            // THEN the composer shows the empty preview notice instead of a rendered draft
            message shouldBe "Nothing to preview"
        }

        @Test
        fun `emptyPreviewMessage - should be null when the draft has something to show`() {
            // WHEN
            val message = emptyPreviewMessage(draft = "**bold**")

            // THEN
            message shouldBe null
        }

        @Test
        fun `preview - should keep the draft of a non blank comment`() {
            // GIVEN
            val viewModel = composerViewModel()

            // WHEN
            viewModel.editorState.setTextAndPlaceCursorAtEnd("**bold**")

            // THEN
            viewModel.currentDraft() shouldBe "**bold**"
        }

        @Test
        fun `applyStyle - should wrap the selection the editor state holds`() {
            // GIVEN the editor holds a whole-text selection
            val viewModel = composerViewModel()
            viewModel.editorState.setTextAndSelectAll("world")

            // WHEN
            viewModel.applyStyle(style = CommentMarkdownStyle.Bold)

            // THEN the markers wrap the selected text and the caret ends after the styled region
            assertSoftly {
                viewModel.currentDraft() shouldBe "**world**"
                viewModel.editorState.selection shouldBe TextRange(index = 9)
            }
        }
    }

    @Nested
    inner class CollapsedTests {
        @Test
        fun `expand - should open the editor`() {
            // GIVEN
            val viewModel = composerViewModel()

            // WHEN
            viewModel.expand()

            // THEN
            viewModel.state.value.isExpanded shouldBe true
        }

        @Test
        fun `collapse - should drop the draft`() {
            // GIVEN
            val viewModel = composerViewModel()
            viewModel.expand()
            viewModel.editorState.setTextAndPlaceCursorAtEnd("hello")

            // WHEN
            viewModel.collapse()

            // THEN
            assertSoftly {
                viewModel.state.value.isExpanded shouldBe false
                viewModel.currentDraft() shouldBe ""
            }
        }

        @Test
        fun `collapse - should drop the failure message of a rejected submission`() {
            // GIVEN
            val viewModel = composerViewModel()
            viewModel.expand()

            // WHEN
            viewModel.collapse()

            // THEN
            viewModel.state.value.failureMessage shouldBe null
        }
    }

    @Nested
    inner class PreviewModeTests {
        @Test
        fun `togglePreview - should switch between the write and the preview mode`() {
            // GIVEN
            val viewModel = composerViewModel()

            // WHEN
            viewModel.togglePreview()

            // THEN
            viewModel.state.value.isPreview shouldBe true
        }

        @Test
        fun `togglePreview - should switch back to the write mode`() {
            // GIVEN
            val viewModel = composerViewModel()
            viewModel.togglePreview()

            // WHEN
            viewModel.togglePreview()

            // THEN
            viewModel.state.value.isPreview shouldBe false
        }
    }

    @Nested
    inner class MentionTests {
        @Test
        fun `insertMention - should replace the active query record the name and place the caret after it`() {
            // GIVEN a composer with a source and an active @query
            val viewModel = composerViewModel(mentionSource = fakeSource())
            viewModel.editorState.setTextAndPlaceCursorAtEnd("hi @an")

            // WHEN a candidate is inserted
            viewModel.insertMention(candidate = candidate(accountId = "712020:aaaa", name = "Anna"))

            // THEN the token replaces the query, the name is recorded, and the caret sits after the inserted text
            assertSoftly {
                viewModel.currentDraft() shouldBe "hi @{712020:aaaa} "
                viewModel.mentionNames["712020:aaaa"] shouldBe "Anna"
                viewModel.editorState.selection shouldBe TextRange("hi @{712020:aaaa} ".length)
            }
        }

        @Test
        fun `insertMention - should do nothing without an active query`() {
            // GIVEN plain text with no @ under the caret
            val viewModel = composerViewModel(mentionSource = fakeSource())
            viewModel.editorState.setTextAndPlaceCursorAtEnd("plain text")

            // WHEN
            viewModel.insertMention(candidate = candidate(accountId = "712020:aaaa", name = "Anna"))

            // THEN nothing changes
            assertSoftly {
                viewModel.currentDraft() shouldBe "plain text"
                viewModel.mentionNames.isEmpty() shouldBe true
            }
        }

        @Test
        fun `collapse - should clear the names and keep the initial names`() {
            // GIVEN a composer seeded with one initial name and one inserted during editing
            val viewModel = composerViewModel(mentionSource = fakeSource(), initialMentionNames = mapOf("712020:seed" to "Seed"))
            viewModel.editorState.setTextAndPlaceCursorAtEnd("hi @an")
            viewModel.insertMention(candidate = candidate(accountId = "712020:aaaa", name = "Anna"))

            // WHEN the composer collapses
            viewModel.collapse()

            // THEN only the initial name survives
            assertSoftly {
                viewModel.mentionNames["712020:seed"] shouldBe "Seed"
                viewModel.mentionNames.containsKey("712020:aaaa") shouldBe false
            }
        }

        @Test
        fun `initialMentionNames - should be normalized`() {
            // GIVEN a composer seeded with a braced, upper-case uuid key
            val viewModel = composerViewModel(
                mentionSource = fakeSource(),
                initialMentionNames = mapOf("{AAAAAAAA-1111-1111-1111-111111111111}" to "Anna")
            )

            // THEN the key is normalized
            viewModel.mentionNames["aaaaaaaa-1111-1111-1111-111111111111"] shouldBe "Anna"
        }

        @Test
        fun `mentionSuggestions - should be null without a source`() {
            // GIVEN a composer with no source
            val viewModel = composerViewModel()

            // THEN it has no suggestion list
            viewModel.mentionSuggestions shouldBe null
        }

        private fun candidate(accountId: String, name: String): MentionCandidate {
            return MentionCandidate(
                uuid = null,
                accountId = accountId,
                displayName = name,
                nickname = null,
                avatarUrl = null,
                tier = MentionCandidateTier.PullRequest
            )
        }

        private fun fakeSource(): CommentMentionSource {
            return object : CommentMentionSource {
                override val currentUserUuid: String? = null

                override fun localCandidates(): List<MentionCandidate> {
                    return emptyList()
                }

                override suspend fun workspaceCandidates(): WorkspaceMentionCandidates? {
                    return null
                }
            }
        }
    }

    @Nested
    inner class InsertImageMarkdownTests {
        private val image = "![image](https://bitbucket.org/ws/my-repo/downloads/a.png)"

        @Test
        fun `insertImageMarkdown - should insert into an empty draft without line breaks`() {
            // WHEN
            val result = insert(text = "", start = 0, end = 0)

            // THEN
            result shouldBe CommentMarkdownTransform(text = image, selectionStart = image.length, selectionEnd = image.length)
        }

        @Test
        fun `insertImageMarkdown - should put the image on its own line before a line the caret starts`() {
            // WHEN
            val result = insert(text = "abc", start = 0, end = 0)

            // THEN
            val caret = image.length + 1
            result shouldBe CommentMarkdownTransform(text = "$image\nabc", selectionStart = caret, selectionEnd = caret)
        }

        @Test
        fun `insertImageMarkdown - should break the line when the caret is in the middle of it`() {
            // WHEN
            val result = insert(text = "abcdef", start = 3, end = 3)

            // THEN
            val caret = 3 + 1 + image.length + 1
            result shouldBe CommentMarkdownTransform(text = "abc\n$image\ndef", selectionStart = caret, selectionEnd = caret)
        }

        @Test
        fun `insertImageMarkdown - should add only a leading line break at the end of the draft`() {
            // WHEN
            val result = insert(text = "abc", start = 3, end = 3)

            // THEN
            result shouldBe CommentMarkdownTransform(text = "abc\n$image", selectionStart = 4 + image.length, selectionEnd = 4 + image.length)
        }

        @Test
        fun `insertImageMarkdown - should add no line break where the line already ends`() {
            // WHEN
            val result = insert(text = "abc\n\ndef", start = 4, end = 4)

            // THEN
            result shouldBe CommentMarkdownTransform(text = "abc\n$image\ndef", selectionStart = 4 + image.length, selectionEnd = 4 + image.length)
        }

        @Test
        fun `insertImageMarkdown - should insert after a selection and keep its text`() {
            // WHEN
            val result = insert(text = "keep this text", start = 0, end = 9)

            // THEN
            result.text shouldBe "keep this\n$image\n text"
        }

        private fun insert(text: String, start: Int, end: Int): CommentMarkdownTransform {
            return insertImageMarkdown(
                text = text,
                selectionStart = start,
                selectionEnd = end,
                alt = "image",
                url = "https://bitbucket.org/ws/my-repo/downloads/a.png"
            )
        }
    }

    @Nested
    inner class UploadImageTests {
        private val url = "https://bitbucket.org/ws/my-repo/downloads/diffy-1-abc.png"
        private val file: Path = Path.of("screenshot.png")

        @Test
        fun `canUploadImage - should be false without an upload callback`() {
            // WHEN
            val viewModel = composerViewModel()

            // THEN
            viewModel.canUploadImage shouldBe false
        }

        @Test
        fun `uploadImage - should insert at the caret the editor has after the upload`(): Unit =
            runBlocking {
                // GIVEN a draft whose caret moves to the start while the upload runs
                lateinit var viewModel: CommentComposerViewModel
                viewModel = uploadingViewModel { _, onResult ->
                    viewModel.editorState.edit { placeCursorBeforeCharAt(0) }
                    onResult(CommentImageUploadResult.Uploaded(markdownUrl = url, altText = "image"))
                }
                viewModel.expand()
                viewModel.editorState.setTextAndPlaceCursorAtEnd("hello")

                // WHEN
                viewModel.uploadImage(file = file)

                // THEN
                assertSoftly {
                    viewModel.canUploadImage shouldBe true
                    viewModel.currentDraft() shouldBe "![image]($url)\nhello"
                    viewModel.state.value.isUploadingImage shouldBe false
                    viewModel.state.value.uploadFailureMessage shouldBe null
                }
            }

        @Test
        fun `uploadImage - should keep the draft and show the message of a failed upload`(): Unit =
            runBlocking {
                // GIVEN
                val viewModel = uploadingViewModel { _, onResult ->
                    onResult(CommentImageUploadResult.Failed(reason = DownloadFailureReason.Forbidden))
                }
                viewModel.expand()
                viewModel.editorState.setTextAndPlaceCursorAtEnd("hello")

                // WHEN
                viewModel.uploadImage(file = file)

                // THEN
                assertSoftly {
                    viewModel.currentDraft() shouldBe "hello"
                    viewModel.state.value.uploadFailureMessage shouldBe DiffyBundle.message("main.branch.comments.image.forbidden")
                    viewModel.state.value.isUploadingImage shouldBe false
                }
            }

        @Test
        fun `uploadImage - should not insert when the editor closed during the upload`(): Unit =
            runBlocking {
                // GIVEN
                lateinit var viewModel: CommentComposerViewModel
                viewModel = uploadingViewModel { _, onResult ->
                    viewModel.collapse()
                    onResult(CommentImageUploadResult.Uploaded(markdownUrl = url, altText = "image"))
                }
                viewModel.expand()
                viewModel.editorState.setTextAndPlaceCursorAtEnd("hello")

                // WHEN
                viewModel.uploadImage(file = file)

                // THEN
                assertSoftly {
                    viewModel.currentDraft() shouldNotContain "![image]"
                    viewModel.state.value.isExpanded shouldBe false
                    viewModel.state.value.isUploadingImage shouldBe false
                }
            }

        @Test
        fun `uploadImage - should be marked as uploading until the callback arrives`(): Unit =
            runBlocking {
                // GIVEN
                lateinit var viewModel: CommentComposerViewModel
                val uploadingDuringCallback = mutableListOf<Boolean>()
                viewModel = uploadingViewModel { _, onResult ->
                    uploadingDuringCallback += viewModel.state.value.isUploadingImage
                    onResult(CommentImageUploadResult.Rejected(reason = CommentImageRejection.TooLarge))
                }
                viewModel.expand()

                // WHEN
                viewModel.uploadImage(file = file)

                // THEN
                assertSoftly {
                    uploadingDuringCallback shouldBe listOf(true)
                    viewModel.state.value.isUploadingImage shouldBe false
                    viewModel.state.value.uploadFailureMessage shouldBe DiffyBundle.message("main.branch.comments.image.tooLarge")
                }
            }

        @Test
        fun `submit - should refuse while an image uploads`(): Unit =
            runBlocking {
                // GIVEN
                val submitted = mutableListOf<String>()
                val viewModel = CommentComposerViewModel(
                    input = CommentInput(
                        label = "comment",
                        placeholder = "",
                        submitLabel = "",
                        submitHint = "",
                        failureMessage = "",
                        submit = { content, onResult ->
                            submitted += content
                            onResult(true)
                        },
                        uploadImage = { _, _ -> }
                    ),
                    startsExpanded = true,
                    callbackContext = Dispatchers.Unconfined
                )
                viewModel.editorState.setTextAndPlaceCursorAtEnd("hello")
                viewModel.state.value = viewModel.state.value.copy(isUploadingImage = true)

                // WHEN
                val accepted = viewModel.submit()

                // THEN
                assertSoftly {
                    accepted shouldBe false
                    submitted shouldBe emptyList()
                    viewModel.currentDraft() shouldBe "hello"
                }
            }

        private fun uploadingViewModel(upload: (file: Path, onResult: (CommentImageUploadResult) -> Unit) -> Unit): CommentComposerViewModel {
            return CommentComposerViewModel(
                input = CommentInput(
                    label = "comment",
                    placeholder = "",
                    submitLabel = "",
                    submitHint = "",
                    failureMessage = "",
                    submit = { _, onResult -> onResult(false) },
                    uploadImage = upload
                ),
                callbackContext = Dispatchers.Unconfined
            )
        }
    }

    private fun composerViewModel(
        mentionSource: CommentMentionSource? = null,
        initialMentionNames: Map<String, String> = emptyMap()
    ): CommentComposerViewModel {
        return CommentComposerViewModel(
            input = CommentInput(
                label = "comment",
                placeholder = "What do you want to say?",
                submitLabel = "Add comment now",
                submitHint = "Ctrl+Enter to add the comment",
                failureMessage = "Could not add the comment.",
                submit = { _, _ -> }
            ),
            mentionSource = mentionSource,
            initialMentionNames = initialMentionNames
        )
    }
}