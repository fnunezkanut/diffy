package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.kiro.KiroCliLoginStatus
import com.github.fnunezkanut.bbcloud.kiro.KiroCliModel
import com.github.fnunezkanut.bbcloud.kiro.KiroCliSessionOptions
import com.github.fnunezkanut.bbcloud.kiro.KiroCliSessionOptionsParser
import com.github.fnunezkanut.bbcloud.kiro.KiroCliSessionOptionsState
import com.github.fnunezkanut.bbcloud.kiro.KiroCliStatus
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanEntry
import com.github.fnunezkanut.bbcloud.workthread.SpecyPromptAttachment
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanFileContent
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRequest
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRun
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRunStatus
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadRecord
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnKind
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnSummary
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class WorkThreadPlanViewModelTest {
    private val projectRoot = Path.of("/home/dev/.worktrees/my-repo--login-fix")

    private val record = WorkThreadRecord(
        name = "20261228-091530",
        branchName = "login-fix",
        worktreePath = projectRoot,
        sourceCheckoutRoot = Path.of("/home/dev/my-repo"),
        repoSlug = "my-repo",
        workspace = null,
        createdAt = Instant.parse("2026-12-24T10:00:00Z"),
        startPoint = "main",
        fetchFailed = false
    )

    private val opus = KiroCliModel(
        id = "opus",
        name = "opus",
        description = "",
        effortLevels = listOf("low", "medium", "high"),
        defaultEffort = "medium"
    )
    private val sonnet = KiroCliModel(
        id = "sonnet",
        name = "sonnet",
        description = "",
        effortLevels = listOf("low", "high"),
        defaultEffort = "low"
    )
    private val auto = KiroCliModel(id = "auto", name = "auto", description = "", effortLevels = emptyList(), defaultEffort = null)

    private val promptOnly = WorkThreadPlanFileContent.initial(prompt = "Fix the login")
    private val withPlan = "$promptOnly\n## Steps\n\n- [ ] 1. Fix it\n"
    private val fullyChecked = "$promptOnly\n## Steps\n\n- [x] 1. Fix it\n"
    private val withoutSteps = "$promptOnly\n## Steps\n\nDescribe the approach in prose.\n"

    private fun loaded(defaultModelId: String? = "opus", memoryReflection: Boolean? = true): KiroCliSessionOptionsState {
        return KiroCliSessionOptionsState.Loaded(
            options = KiroCliSessionOptions(models = listOf(auto, opus, sonnet), defaultModelId = defaultModelId, memoryReflection = memoryReflection)
        )
    }

    private fun viewModel(): WorkThreadPlanViewModel {
        return WorkThreadPlanViewModel(projectRoot = projectRoot)
    }

    @Nested
    inner class Flow {
        private val implementing = record.copy(name = "20261228-091530.FixTheLogin")

        @Test
        fun `promptPurpose - should plan, then clarify a written plan, then implement once the plan has its slug`() {
            // GIVEN
            val viewModel = viewModel()

            // WHEN
            val beforeRecord = viewModel.state.value.promptPurpose
            viewModel.showRecord(record = record)
            val noPlan = viewModel.state.value.promptPurpose
            viewModel.onPlanFileContent(content = withPlan)
            val written = viewModel.state.value.promptPurpose
            viewModel.showRecord(record = implementing)
            val renamed = viewModel.state.value.promptPurpose

            // THEN
            assertSoftly {
                beforeRecord shouldBe WorkThreadTurnKind.Plan
                noPlan shouldBe WorkThreadTurnKind.Plan
                written shouldBe WorkThreadTurnKind.Clarify
                renamed shouldBe WorkThreadTurnKind.Implement
            }
        }

        @Test
        fun `canSend - should be false while kiro-cli is not logged in to Kiro`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onKiroOptions(options = loaded())

            // WHEN
            viewModel.onKiroLogin(status = KiroCliLoginStatus.NotLoggedIn)
            val loggedOut = viewModel.state.value
            viewModel.onKiroLogin(status = KiroCliLoginStatus.LoggedIn(accountType = "IamIdentityCenter"))
            val loggedIn = viewModel.state.value

            // THEN
            assertSoftly {
                loggedOut.isKiroNotLoggedIn shouldBe true
                loggedOut.canSend shouldBe false
                loggedIn.isKiroNotLoggedIn shouldBe false
                loggedIn.canSend shouldBe true
            }
        }

        @Test
        fun `canSend - should not need a record, so the first prompt can create the plan`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onKiroOptions(options = loaded())

            // WHEN
            val canSubmit = viewModel.canSubmit(text = "Fix the login")
            val blank = viewModel.canSubmit(text = "  ")
            val request = viewModel.submitPrompt(text = "Fix the login")

            // THEN
            assertSoftly {
                canSubmit shouldBe true
                blank shouldBe false
                request.shouldBeNull()
            }
        }

        @Test
        fun `onPlanFileContent - should keep planWritten false for the prompt alone and the placeholder`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.showRecord(record = record)

            // WHEN
            viewModel.onPlanFileContent(content = WorkThreadPlanFileContent.placeholder(workThreadName = "login-fix"))
            val afterPlaceholder = viewModel.state.value.planWritten
            viewModel.onPlanFileContent(content = promptOnly)

            // THEN
            assertSoftly {
                afterPlaceholder shouldBe false
                viewModel.state.value.planWritten shouldBe false
                viewModel.state.value.showImplementButton shouldBe false
            }
        }

        @Test
        fun `showImplementButton - should show once the plan is written and hide during a turn`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.showRecord(record = record)

            // WHEN
            viewModel.onPlanFileContent(content = withPlan)
            val idle = viewModel.state.value
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Running, kind = WorkThreadTurnKind.Clarify))
            val running = viewModel.state.value
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Compacting, kind = WorkThreadTurnKind.Implement))
            val compacting = viewModel.state.value

            // THEN
            assertSoftly {
                idle.showImplementButton shouldBe true
                idle.isContinuingImplementation shouldBe false
                idle.planStepsRemaining shouldBe 1
                idle.allStepsImplemented shouldBe false
                running.showImplementButton shouldBe false
                compacting.showImplementButton shouldBe false
                compacting.isRunning shouldBe true
            }
        }

        @Test
        fun `isImplementButtonPrimary - should follow the open questions in the plan file`() {
            // GIVEN
            val twoQuestions = "$withPlan\n## Open questions\n\n1. A?\n2. B?\n"
            val oneQuestion = "$withPlan\n## Open questions\n\n2. B?\n"
            val viewModel = viewModel()
            viewModel.showRecord(record = record)

            // WHEN
            viewModel.onPlanFileContent(content = twoQuestions)
            val asked = viewModel.state.value
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Running, kind = WorkThreadTurnKind.Clarify))
            viewModel.onPlanFileContent(content = oneQuestion)
            val partlyAnswered = viewModel.state.value
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Completed, kind = WorkThreadTurnKind.Clarify))
            viewModel.onPlanFileContent(content = withPlan)
            val answered = viewModel.state.value

            // THEN
            assertSoftly {
                asked.planOpenQuestions shouldBe 2
                asked.isAwaitingClarification shouldBe true
                asked.isImplementButtonPrimary shouldBe false
                partlyAnswered.planOpenQuestions shouldBe 1
                partlyAnswered.isImplementButtonPrimary shouldBe false
                answered.planOpenQuestions shouldBe 0
                answered.isAwaitingClarification shouldBe false
                answered.isImplementButtonPrimary shouldBe true
            }
        }

        @Test
        fun `showClarifyButton - should show for questions with options and hide while running or implementing`() {
            // GIVEN
            val withOptions = "$withPlan\n## Open questions\n\n1. A?\n- 1a yes (recommended)\n- 1b no\n2. Free text?\n"
            val withoutOptions = "$withPlan\n## Open questions\n\n1. A?\n"
            val viewModel = viewModel()
            viewModel.showRecord(record = record)
            val implementingViewModel = viewModel()
            implementingViewModel.showRecord(record = implementing)

            // WHEN
            viewModel.onPlanFileContent(content = withOptions)
            val asked = viewModel.state.value
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Running, kind = WorkThreadTurnKind.Clarify))
            val running = viewModel.state.value
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Completed, kind = WorkThreadTurnKind.Clarify))
            viewModel.onPlanFileContent(content = withoutOptions)
            val unparsed = viewModel.state.value
            implementingViewModel.onPlanFileContent(content = withOptions)
            val implementingState = implementingViewModel.state.value

            // THEN
            assertSoftly {
                asked.planQuestions.map { question -> question.number } shouldBe listOf(1)
                asked.showClarifyButton shouldBe true
                running.showClarifyButton shouldBe false
                unparsed.planOpenQuestions shouldBe 1
                unparsed.showClarifyButton shouldBe false
                implementingState.showClarifyButton shouldBe false
            }
        }

        @Test
        fun `isImplementButtonPrimary - should be true again once the plan is implementing`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.showRecord(record = implementing)

            // WHEN
            viewModel.onPlanFileContent(content = "$withPlan\n## Open questions\n\n1. A?\n")
            val state = viewModel.state.value

            // THEN
            assertSoftly {
                state.planOpenQuestions shouldBe 1
                state.isAwaitingClarification shouldBe false
                state.isImplementButtonPrimary shouldBe true
            }
        }

        @Test
        fun `showImplementButton - should hide once every plan step is checked`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.showRecord(record = implementing)
            viewModel.onPlanFileContent(content = withPlan)

            // WHEN
            val renamedOnly = viewModel.state.value
            viewModel.onRun(
                run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.PartlyImplemented, kind = WorkThreadTurnKind.Implement, remainingSteps = 2)
            )
            val partly = viewModel.state.value
            viewModel.onPlanFileContent(content = fullyChecked)
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Completed, kind = WorkThreadTurnKind.Implement))
            val implemented = viewModel.state.value

            // THEN
            assertSoftly {
                renamedOnly.isImplemented shouldBe false
                renamedOnly.showImplementButton shouldBe true
                partly.showImplementButton shouldBe true
                partly.isContinuingImplementation shouldBe true
                implemented.showImplementButton shouldBe false
                implemented.allStepsImplemented shouldBe true
                implemented.isImplemented shouldBe true
                implemented.promptPurpose shouldBe WorkThreadTurnKind.Implement
            }
        }

        @Test
        fun `showCommitChangesButton - should replace Build Plan once every step is checked in a git project`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.showRecord(record = implementing)
            viewModel.onGitRepositories(present = true)

            // WHEN
            viewModel.onPlanFileContent(content = withPlan)
            val unchecked = viewModel.state.value
            viewModel.onPlanFileContent(content = fullyChecked)
            val built = viewModel.state.value
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Running, kind = WorkThreadTurnKind.Implement))
            val running = viewModel.state.value
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Completed, kind = WorkThreadTurnKind.Implement))
            viewModel.onGitRepositories(present = false)
            val withoutGit = viewModel.state.value

            // THEN
            assertSoftly {
                unchecked.showCommitChangesButton shouldBe false
                unchecked.showImplementButton shouldBe true
                built.showCommitChangesButton shouldBe true
                built.showImplementButton shouldBe false
                running.showCommitChangesButton shouldBe false
                withoutGit.showCommitChangesButton shouldBe false
                withoutGit.showImplementButton shouldBe false
            }
        }

        @Test
        fun `onPlanFileContent - should track unchecked steps so a fully checked plan hides Build Plan`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.showRecord(record = record)

            // WHEN
            viewModel.onPlanFileContent(content = fullyChecked)
            val checked = viewModel.state.value
            viewModel.onPlanFileContent(content = withPlan)
            val unchecked = viewModel.state.value
            viewModel.onPlanFileContent(content = withoutSteps)
            val noTasks = viewModel.state.value

            // THEN
            assertSoftly {
                checked.planWritten shouldBe true
                checked.planStepsTotal shouldBe 1
                checked.planStepsRemaining shouldBe 0
                checked.allStepsImplemented shouldBe true
                checked.showImplementButton shouldBe false
                unchecked.planStepsTotal shouldBe 1
                unchecked.planStepsRemaining shouldBe 1
                unchecked.allStepsImplemented shouldBe false
                noTasks.planStepsTotal shouldBe 0
                noTasks.planStepsRemaining shouldBe 0
                noTasks.allStepsImplemented shouldBe false
            }
        }

        @Test
        fun `onPlanOpenInEditor - should only update when the editor state changes`() {
            // GIVEN
            val viewModel = viewModel()
            val initial = viewModel.state.value

            // WHEN
            viewModel.onPlanOpenInEditor(open = false)
            val unchanged = viewModel.state.value
            viewModel.onPlanOpenInEditor(open = true)
            val open = viewModel.state.value

            // THEN
            assertSoftly {
                initial.planOpenInEditor shouldBe false
                unchanged shouldBe initial
                open.planOpenInEditor shouldBe true
            }
        }
    }

    @Nested
    inner class Runs {
        @Test
        fun `onRun - should mark the plan written when a running plan completes`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.showRecord(record = record)
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Starting))
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Running))

            // WHEN
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Completed))

            // THEN
            viewModel.state.value.planWritten shouldBe true
        }

        @Test
        fun `onRun - should keep planWritten when a Clarify or Implement turn starts`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.showRecord(record = record)
            viewModel.onPlanFileContent(content = withPlan)

            // WHEN
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Starting, kind = WorkThreadTurnKind.Clarify))

            // THEN
            viewModel.state.value.planWritten shouldBe true
        }

        @Test
        fun `onRun - should clear planWritten when a new run starts`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onPlanFileContent(content = withPlan)
            viewModel.showRecord(record = record)

            // WHEN
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Starting))
            viewModel.onPlanFileContent(content = withPlan)

            // THEN
            assertSoftly {
                viewModel.state.value.planWritten shouldBe false
                viewModel.state.value.isRunning shouldBe true
            }
        }

        @Test
        fun `submitPrompt - should build the request from the choices, and refuse blank text, an active run or no record`() {
            // GIVEN
            val withoutRecord = viewModel()
            withoutRecord.onKiroOptions(options = loaded())
            val viewModel = viewModel()
            viewModel.showRecord(record = record)
            viewModel.onKiroOptions(options = loaded())
            viewModel.selectEffort(level = "high")

            // WHEN
            val blank = viewModel.submitPrompt(text = "  ")
            val noRecord = withoutRecord.submitPrompt(text = "Plan it")
            val request = viewModel.submitPrompt(text = "Plan it")
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Running))
            val whileRunning = viewModel.submitPrompt(text = "Again")

            // THEN
            assertSoftly {
                blank.shouldBeNull()
                noRecord.shouldBeNull()
                whileRunning.shouldBeNull()
                request shouldBe WorkThreadPlanRequest(
                    worktreePath = projectRoot,
                    projectRoot = projectRoot,
                    workThreadName = "20261228-091530",
                    prompt = "Plan it",
                    modelId = "opus",
                    effort = "high",
                    memoryReflection = true
                )
                viewModel.state.value.lastRequest shouldBe request
            }
        }

        @Test
        fun `submitPrompt - should send the current kind of turn`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onKiroOptions(options = loaded())

            // WHEN
            viewModel.showRecord(record = record)
            val plan = viewModel.submitPrompt(text = "Plan it")?.kind
            viewModel.onPlanFileContent(content = withPlan)
            val clarify = viewModel.submitPrompt(text = "1a, 2b")?.kind
            viewModel.showRecord(record = record.copy(name = "20261228-091530.FixTheLogin"))
            val implement = viewModel.submitPrompt(text = "Skip step 3")?.kind

            // THEN
            assertSoftly {
                plan shouldBe WorkThreadTurnKind.Plan
                clarify shouldBe WorkThreadTurnKind.Clarify
                implement shouldBe WorkThreadTurnKind.Implement
            }
        }

        @Test
        fun `implementRequest - should carry the typed text, be automatic when blank and refuse while running`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onKiroOptions(options = loaded())
            viewModel.showRecord(record = record)
            viewModel.onPlanFileContent(content = withPlan)

            // WHEN
            val withText = viewModel.implementRequest(text = "  keep the old API  ")
            val automatic = viewModel.implementRequest(text = "")
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Compacting, kind = WorkThreadTurnKind.Implement))
            val whileRunning = viewModel.implementRequest(text = "")

            // THEN
            assertSoftly {
                withText?.kind shouldBe WorkThreadTurnKind.Implement
                withText?.prompt shouldBe "keep the old API"
                automatic?.isAutomatic shouldBe true
                whileRunning.shouldBeNull()
            }
        }

        @Test
        fun `canRetry and retryRequest - should repeat Plan and Clarify turns but not Implement turns`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onKiroOptions(options = loaded())
            viewModel.showRecord(record = record)
            viewModel.onPlanFileContent(content = withPlan)
            val clarify = viewModel.submitPrompt(text = "1a")

            // WHEN
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Failed, kind = WorkThreadTurnKind.Clarify))
            val clarifyRetry = viewModel.state.value.canRetry
            val retried = viewModel.retryRequest()
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Failed, kind = WorkThreadTurnKind.Implement))
            val implementRetry = viewModel.state.value.canRetry

            // THEN
            assertSoftly {
                clarifyRetry shouldBe true
                retried shouldBe clarify
                implementRetry shouldBe false
            }
        }

        @Test
        fun `onKiroCliStatus - should keep the installed version`() {
            // GIVEN
            val viewModel = viewModel()

            // WHEN
            viewModel.onKiroCliStatus(status = KiroCliStatus.Found(path = "/usr/local/bin/kiro-cli", version = "3.13.0"))
            val found = viewModel.state.value.kiroCliVersion
            viewModel.onKiroCliStatus(status = KiroCliStatus.NotSet)

            // THEN
            assertSoftly {
                found shouldBe "3.13.0"
                viewModel.state.value.kiroCliVersion.shouldBeNull()
            }
        }
    }

    @Nested
    inner class KiroChoices {
        @Test
        fun `onKiroOptions - should start on the default model, its default effort and the memory default`() {
            // GIVEN
            val viewModel = viewModel()

            // WHEN
            viewModel.onKiroOptions(options = loaded())

            // THEN
            val state = viewModel.state.value
            assertSoftly {
                state.selectedModelId shouldBe "opus"
                state.selectedEffort shouldBe "medium"
                state.memoryReflection shouldBe true
            }
        }

        @Test
        fun `onKiroOptions - should use the first model when the default is unknown and hide memory when not offered`() {
            // GIVEN
            val viewModel = viewModel()

            // WHEN
            viewModel.onKiroOptions(options = loaded(defaultModelId = null, memoryReflection = null))

            // THEN
            val state = viewModel.state.value
            assertSoftly {
                state.selectedModelId shouldBe "auto"
                state.selectedEffort.shouldBeNull()
                state.memoryReflection.shouldBeNull()
            }
        }

        @Test
        fun `showRecord - should preselect the saved choices that are still offered`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onKiroOptions(options = loaded())

            // WHEN
            viewModel.showRecord(record = record.copy(kiroModelId = "sonnet", kiroEffort = "high", kiroMemoryReflection = false))

            // THEN
            val state = viewModel.state.value
            assertSoftly {
                state.selectedModelId shouldBe "sonnet"
                state.selectedEffort shouldBe "high"
                state.memoryReflection shouldBe false
            }
        }

        @Test
        fun `onKiroOptions - should use auto with the fallback options and keep the saved choices out of the request`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.showRecord(record = record.copy(kiroModelId = "claude-opus-4.6", kiroEffort = "high"))

            // WHEN
            viewModel.onKiroOptions(options = KiroCliSessionOptionsState.Loaded(options = KiroCliSessionOptionsParser.autoFallback(result = null)))
            val request = viewModel.submitPrompt(text = "Fix the login")

            // THEN
            val state = viewModel.state.value
            assertSoftly {
                state.selectedModelId shouldBe "auto"
                state.selectedEffort.shouldBeNull()
                state.isFallbackOptions shouldBe true
                state.canSend shouldBe true
                request?.modelId shouldBe "auto"
                request?.saveChoices shouldBe false
            }
        }

        @Test
        fun `onKiroOptions - should apply the saved choices once the real models follow the fallback`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.showRecord(record = record.copy(kiroModelId = "sonnet", kiroEffort = "high"))
            viewModel.onKiroOptions(options = KiroCliSessionOptionsState.Loaded(options = KiroCliSessionOptionsParser.autoFallback(result = null)))

            // WHEN
            viewModel.onKiroOptions(options = loaded())

            // THEN
            val state = viewModel.state.value
            assertSoftly {
                state.selectedModelId shouldBe "sonnet"
                state.selectedEffort shouldBe "high"
                state.isFallbackOptions shouldBe false
            }
        }

        @Test
        fun `onKiroOptions - should fall back to the default model when the saved one is gone`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.showRecord(record = record.copy(kiroModelId = "removed", kiroEffort = "max"))

            // WHEN
            viewModel.onKiroOptions(options = loaded())

            // THEN
            assertSoftly {
                viewModel.state.value.selectedModelId shouldBe "opus"
                viewModel.state.value.selectedEffort shouldBe "medium"
            }
        }

        @Test
        fun `showRecord - should not override a choice the user already made`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onKiroOptions(options = loaded())
            viewModel.selectModel(modelId = "auto")

            // WHEN
            viewModel.showRecord(record = record.copy(kiroModelId = "sonnet"))

            // THEN
            viewModel.state.value.selectedModelId shouldBe "auto"
        }

        @Test
        fun `selectModel - should keep an effort the new model offers and else use its default`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onKiroOptions(options = loaded())
            viewModel.selectEffort(level = "high")

            // WHEN
            viewModel.selectModel(modelId = "sonnet")
            val kept = viewModel.state.value.selectedEffort
            viewModel.selectModel(modelId = "auto")
            val none = viewModel.state.value.selectedEffort
            viewModel.selectModel(modelId = "opus")

            // THEN
            assertSoftly {
                kept shouldBe "high"
                none.shouldBeNull()
                viewModel.state.value.selectedEffort shouldBe "medium"
            }
        }

        @Test
        fun `setMemoryReflection - should turn memory off and keep the choice when the options load again`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onKiroOptions(options = loaded())

            // WHEN
            viewModel.setMemoryReflection(enabled = false)
            viewModel.onKiroOptions(options = loaded())

            // THEN
            viewModel.state.value.memoryReflection shouldBe false
        }
    }

    @Nested
    inner class OpenPlan {
        @Test
        fun `canOpenPlan - is offered once a plan exists and not while a run is active`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onPlanFileContent(content = withPlan)
            val beforeRun = viewModel.state.value.canOpenPlan

            // WHEN
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Running))

            // THEN
            assertSoftly {
                beforeRun shouldBe true
                viewModel.state.value.canOpenPlan shouldBe false
            }
        }
    }

    @Nested
    inner class ExistingSessions {
        private val entry = SpecyPlanEntry(
            path = projectRoot.resolve(".agents/plans/notes.md"),
            fileName = "notes.md",
            recordName = "notes",
            planFileName = "notes.md",
            time = Instant.parse("2026-12-28T10:00:00Z")
        )

        @Test
        fun `showSessionsHeader - should show on an empty page once the plans are listed`() {
            // GIVEN
            val viewModel = viewModel()
            val beforeListing = viewModel.state.value.showSessionsHeader

            // WHEN
            viewModel.onExistingPlans(plans = listOf(entry))

            // THEN
            assertSoftly {
                beforeListing shouldBe false
                viewModel.state.value.showSessionsHeader shouldBe true
                viewModel.state.value.existingPlans shouldBe listOf(entry)
            }
        }

        @Test
        fun `showSessionsHeader - should hide while a run is active and once a turn exists`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onExistingPlans(plans = emptyList())

            // WHEN
            viewModel.onRun(run = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Restoring))
            val restoring = viewModel.state.value.showSessionsHeader
            viewModel.onRun(
                run = WorkThreadPlanRun(
                    status = WorkThreadPlanRunStatus.Completed,
                    turns = listOf(WorkThreadTurnSummary(kind = WorkThreadTurnKind.Plan, startedAt = null))
                )
            )

            // THEN
            assertSoftly {
                restoring shouldBe false
                viewModel.state.value.showSessionsHeader shouldBe false
            }
        }

        @Test
        fun `currentPlanFileName and isNewPlan - should follow the record`() {
            // GIVEN
            val viewModel = viewModel()
            val empty = viewModel.state.value.isNewPlan

            // WHEN
            viewModel.showRecord(record = record)
            val specyName = viewModel.state.value.currentPlanFileName
            viewModel.showRecord(record = record.copy(name = "notes", planFileName = "notes.md"))

            // THEN
            assertSoftly {
                empty shouldBe true
                specyName shouldBe "20261228-091530.plan.md"
                viewModel.state.value.currentPlanFileName shouldBe "notes.md"
                viewModel.state.value.isNewPlan shouldBe false
            }
        }

        @Test
        fun `isImplementing - a plan file without a Specy name is implementing after an Implement turn`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.showRecord(record = record.copy(name = "notes", planFileName = "notes.md"))
            viewModel.onPlanFileContent(content = withPlan)
            val beforeImplement = viewModel.state.value.isImplementing

            // WHEN
            viewModel.onRun(
                run = WorkThreadPlanRun(
                    status = WorkThreadPlanRunStatus.PartlyImplemented,
                    kind = WorkThreadTurnKind.Implement,
                    turns = listOf(WorkThreadTurnSummary(kind = WorkThreadTurnKind.Implement, startedAt = null))
                )
            )

            // THEN
            assertSoftly {
                beforeImplement shouldBe false
                viewModel.state.value.isImplementing shouldBe true
                viewModel.state.value.promptPurpose shouldBe WorkThreadTurnKind.Implement
            }
        }

        @Test
        fun `seedChoices - should preselect the previous plan's choices without a record`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onKiroOptions(options = loaded())

            // WHEN
            viewModel.seedChoices(previous = record.copy(kiroModelId = "sonnet", kiroEffort = "high", kiroMemoryReflection = false))

            // THEN
            val state = viewModel.state.value
            assertSoftly {
                state.record.shouldBeNull()
                state.selectedModelId shouldBe "sonnet"
                state.selectedEffort shouldBe "high"
                state.memoryReflection shouldBe false
            }
        }

        @Test
        fun `submitPrompt - should carry the plan file name of a continued plan`() {
            // GIVEN
            val viewModel = viewModel()
            viewModel.onKiroOptions(options = loaded())
            viewModel.showRecord(record = record.copy(name = "notes", planFileName = "notes.md"))

            // WHEN
            val request = viewModel.submitPrompt(text = "Fix the login")

            // THEN
            assertSoftly {
                request?.workThreadName shouldBe "notes"
                request?.planFileName shouldBe "notes.md"
            }
        }
    }

    @Nested
    inner class Attachments {
        @TempDir
        lateinit var dir: Path

        private fun file(name: String): Path {
            val path = dir.resolve(name)
            Files.writeString(path, "x")
            return path
        }

        private fun ready(): WorkThreadPlanViewModel {
            val viewModel = viewModel()
            viewModel.showRecord(record = record)
            viewModel.onKiroOptions(options = loaded())
            return viewModel
        }

        @Test
        fun `addAttachments - should add files once, skip folders and cap the total`() {
            // GIVEN
            val viewModel = ready()
            val shot = file("shot.png")
            val folder = Files.createDirectory(dir.resolve("folder"))

            // WHEN
            viewModel.addAttachments(paths = listOf(shot, shot, folder), source = "drop")
            val first = viewModel.state.value
            viewModel.addAttachments(paths = (1..12).map { file("f$it.txt") }, source = "drop")
            val capped = viewModel.state.value

            // THEN
            assertSoftly {
                first.attachments shouldBe listOf(shot)
                first.attachmentNotice.shouldNotBeNull()
                capped.attachments.size shouldBe 10
                capped.attachmentNotice.shouldNotBeNull()
            }
        }

        @Test
        fun `removeAttachment - should remove one file and clear the notice`() {
            // GIVEN
            val viewModel = ready()
            val one = file("one.png")
            val two = file("two.png")
            viewModel.addAttachments(paths = listOf(one, two), source = "Add files button")

            // WHEN
            viewModel.removeAttachment(path = one)

            // THEN
            viewModel.state.value.attachments shouldBe listOf(two)
        }

        @Test
        fun `submitPrompt and implementRequest - should carry the attachments, clear the pending ones and keep them for a retry`() {
            // GIVEN
            val viewModel = ready()
            val shot = file("shot.png")
            val attachment = SpecyPromptAttachment(path = shot, displayName = "shot.png", mimeType = "image/png")
            viewModel.addAttachments(paths = listOf(shot), source = "drop")

            // WHEN
            val request = viewModel.submitPrompt(text = "Plan it", attachments = listOf(attachment))
            val pendingAfter = viewModel.state.value.attachments
            val retry = viewModel.retryRequest()

            // THEN
            assertSoftly {
                request?.attachments shouldBe listOf(attachment)
                pendingAfter shouldBe emptyList()
                retry?.attachments shouldBe listOf(attachment)
            }
        }

        @Test
        fun `submitPrompt and implementRequest - should carry the skill name and keep it for a retry`() {
            // GIVEN
            val viewModel = ready()

            // WHEN
            val request = viewModel.submitPrompt(text = "/review Plan it", skillName = "review")
            val retry = viewModel.retryRequest()
            viewModel.onPlanFileContent(content = withPlan)
            val implement = viewModel.implementRequest(text = "/review", skillName = "review")
            val plain = viewModel.implementRequest(text = "Go")

            // THEN
            assertSoftly {
                request?.skillName shouldBe "review"
                retry?.skillName shouldBe "review"
                implement?.skillName shouldBe "review"
                plain?.skillName.shouldBeNull()
            }
        }

        @Test
        fun `implementRequest - should carry the attachments`() {
            // GIVEN
            val viewModel = ready()
            viewModel.onPlanFileContent(content = withPlan)
            val attachment = SpecyPromptAttachment(path = file("a.txt"), displayName = "a.txt", mimeType = null)

            // WHEN
            val request = viewModel.implementRequest(text = "", attachments = listOf(attachment))

            // THEN
            request?.attachments shouldBe listOf(attachment)
        }
    }
}