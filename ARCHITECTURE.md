# Architecture

This file describes how the diffy IntelliJ plugin source is organized. For build commands, coding standards, and
logging rules, see [AGENTS.md](AGENTS.md). For user-facing features, see [README.md](README.md).

All Kotlin sources live under `src/main/kotlin/com/github/fnunezkanut/bbcloud/`. Extension points, services, tool
windows, and editors are registered in [`plugin.xml`](src/main/resources/META-INF/plugin.xml). User-visible strings
live in `DiffyBundle` (`messages/DiffyBundle.properties`).

## Layers

```
UI (Compose Screen  <-  UiState  <-  ViewModel, hosted by a Swing *Panel)
        |
Application services (Diffy*Service, git and project helpers)
        |
Bitbucket clients (OkHttp*Client, Bitbucket*Client)  ->  response parsers (Bitbucket*ResponseParser)
        |
Credentials (PasswordSafe) and persisted settings (DiffySettings)
```

- Higher layers depend on lower layers only. Clients return sealed result types (for example
  `PullRequestListResult`, `ReviewerQueueQueryResult`) instead of throwing, and the UI layer decides the user-facing
  outcome and logs the throwable once (see AGENTS.md, Logging).
- Parsers are pure functions over JSON strings. They are unit tested without HTTP.

## Packages

| Package | Responsibility |
| --- | --- |
| `auth` | Bitbucket Cloud OAuth 2.0 (PKCE) login and the access-token layer: the login service and flow, the local callback server, the token-endpoint client, the access-token provider (the OAuth access token), the online credential validator, and the 401-retry OkHttp `Authenticator`. See "Authentication" below. |
| `bitbucket` | Bitbucket Cloud REST clients, URL builders, JSON parsers, and domain models (pull requests, comments, tasks, build statuses, reviewers). Also holds the application services that combine clients with the access-token provider (`DiffyAuthoredPullRequestService`, `DiffyWatchedProjectsPullRequestService`, `DiffyOpenPullRequestService`, `DiffyProjectRepositoryLinkService`). `DiffyWorkspaceRepositoryService` searches the workspace repositories (`searchRepositories`, one page of 50 through the BBQL `q=` filter on slug or name) and re-checks one repository against Bitbucket before it is cloned, through `BitbucketRepositoryListClient` and `BitbucketRepositoryListResponseParser`. It can still list the workspace from a saved list (max age 24 hours), but Checkout Project no longer reads that list. `BitbucketPullRequestClient.listMergeChecks` reads `mergeability/checks` and returns a `MergeChecksResult` (`Loaded` with one `PullRequestMergeCheck` subtype per check type, or `Unavailable` with HTTP 429, HTTP 500 or other as the reason). The `MergeChecksFilter` picks between all checks except Git (the overview) and the request that includes the Git check, which `DiffyOpenPullRequestService.pullRequestGitMergeability` runs on its own because Bitbucket computes it slowly. `MergeChecksBackoff` spaces the requests after a 429 (30 seconds, doubling, up to 5 minutes). |
| `cache` | Persisted, application-level cache of Bitbucket pull request metadata (`DiffyPullRequestCache`, its XML state `DiffyPullRequestCacheState`, the row codec, listing snapshots, and retention). Read and written by the Bitbucket services; see "Pull request cache" below. `DiffyWorkspaceRepositoryCache` and `DiffyWorkspaceRepositoryCacheState` (`bbcloud-workspace-repositories.xml`) keep one snapshot of the workspace repository list; it is cleared with the pull request cache through `onCleared`. |
| `config` | `DiffyConfigurationService`: the single facade the UI uses for setup state, workspace, projects directory, watched projects, and list filters. |
| `credentials` | `DiffyCredentialStore` and its `PasswordSafe` implementation. Holds the OAuth token bundle (access token, refresh token, expiry). It can also delete the API token entry that older plugin versions stored (`clearLegacyApiToken`); that entry is never read. |
| `git` | Git command execution, worktree creation and removal (`DiffyWorktreeService.deleteOrphanWorktreeFolder` deletes a PR work tree folder without git when no source checkout is found), branch checkout, parsers for git output, `GitHeadBranchReader` (reads a project's current branch from its `HEAD` file), `PrBranchSyncEngine` (fetches, inspects and fast-forwards the local PR source and destination branches through the `GitCommandRunner` seam, driven by the pure `PrBranchFastForwardPolicy`), and `DiffyPrBranchSyncService` (project service in a PR work tree window that serializes syncs and publishes the `PR_BRANCHES_SYNCED` topic, which `WorktreeLocalBehindRemoteBarViewModel` uses to refresh the red bar), `LocalBranchState` / `LocalBranchStateLoader` (local source branch versus its remote ref, with `GitBranchRefResolver` and `PrRemoteResolver` for ref lookup), `WorkingTreeSourceChanges` (swaps the commit-bound after-revision of PR changes for the work tree file) and `EditableSourceSide` (the decision passed into `loadPullRequestChanges`). `MainBranchChooser` (pure: picks `main` or `master`, and when both exist uses the ref names that decorate the last 50 commits of `HEAD`) and `GitMainBranchLocator` (resolves the remote tracking ref first, no fetch; caches the answer per repository until `HEAD` or the refs move). `DiffyProjectCloneService` clones a workspace repository over SSH into the projects directory through git4idea (behind the `GitCloneRunner` seam) and deletes a partial folder on failure or cancel. `RebaseBackupRefs` (pure: backup ref names under `refs/diffy/backups`, pruning, restore command) and `RebaseBackupWriter` (writes and prunes those refs through the `GitCommandRunner` seam, returning `RebaseBackupResult`) back up a work tree before "Rebase onto latest with AI". `DiffyMainBranchAutoUpdateService` is the "Auto-update main branches" job (an application service started by `DiffyMainBranchAutoUpdateStartupActivity` and by the setting). Every 5 minutes plus a 0-30 s jitter it visits the watched clones one at a time, fetches only the Bitbucket main branch, and applies `MainBranchSyncPolicy` (fast-forward only; it never touches a work tree other than the clone root) through `PrBranchSyncEngine`. Results (`MainBranchSyncStatus`) are published as a `StateFlow` that the Watched Projects tab shows. Its git calls pass `background = true` to `GitCommandRunner`, which runs git as a plain process with no prompts (`backgroundEnvironment`) and a 60 s timeout. After 3 failed fetches a project is retried only every 30 minutes and one balloon is shown. `WorktreeListOutput.entries` parses `git worktree list --porcelain` into `WorktreeEntry` records (path, head, branch, bare, detached, locked, prunable). |
| `git/view` | The platform-free data layer of the Bitbucket git view. Parsers for `git log` (`GitLogOutputParser`, with ref decorations), `git for-each-ref` (`GitRefsOutputParser`), `git stash list` (`GitStashListParser`) and `git status --porcelain=v2 -z` (`GitStatusPorcelainV2Parser`); `RemoteRefTree` (remote branches as a folder tree); `BranchWorktreeIndicator` (which local branches are checked out in another worktree, missing worktrees included); `CommitGraphLayout` (`GraphLayoutState`, lane assignment that continues across pages). `GitCliGitViewDataSource` implements `GitViewDataSource`: reads run through the `GitViewProcessRunner` seam (`--no-optional-locks`, raw stdout, 60 s timeout) and the only writes are stage, unstage and `git worktree prune` through `GitCommandRunner`. |
| `ui/gitview` | The Bitbucket git view. `OpenBitbucketGitViewAction` is the git icon in the main toolbar (and the Git menu), visible only when `BitbucketGitViewRepositoryLocator` (project service, cached, cleared on repository and VCS mapping changes) finds a Bitbucket remote. It opens a `<project>.bitbucket` editor tab (`DiffyGitViewVirtualFile`, `DiffyGitViewFileType`, `DiffyGitViewFileEditorProvider`, `DiffyGitViewEditorOpener`). `DiffyGitViewFileEditor` arranges the tab with Swing `OnePixelSplitter`s: a Compose header (toolbar, branch and worktree header, messages) on top, the Compose sidebar (branches, tags, remotes and stashes) on the left, the Compose options bar and commit table (graph and an "Uncommitted changes" row) at the top right, and the Compose pending files (with staging) next to the Swing `GitViewDiffPane` at the bottom right. Each area is its own Compose panel reading the shared `GitViewViewModel`; the editor pushes the selected file to the diff pane. `GitViewDiffPane` embeds the IntelliJ diff viewer (HEAD against the working tree) and shows a message for binary, over 5 MB and submodule changes. `GitViewViewModel` owns the `GitViewUiState`, with debounced refreshes on git and change list events, paging, and optimistic staging. Commit, pull, push, fetch, branch, merge, stash and tag buttons delegate to the IntelliJ actions; the Commit button carries a badge with the number of uncommitted files (`GitViewPlatformActions`). |
| `ui/diffmain` | "Diff this file against main" in the editor text popup and the editor tab popup. `DiffAgainstMainAction` is shown (with the branch name in its text) on a named branch other than `main` and `master`, for a local, non-binary, non-ignored file in a Git repository with a `main` or `master` ref, unless `HEAD` is already at that ref's commit (`DiffAgainstMainEligibility`). `DiffAgainstMainOpener` reads the file from the main ref in a background task and opens a `SimpleDiffRequest` (main ref on the left, the live working tree document on the right; a file missing on main shows an empty left side). The request carries `DIFF_AGAINST_MAIN_KEY`, so `PullRequestDiffBarsDiffExtension` adds no pull request bars to it. |
| `project` | Mapping local checkouts and PR worktrees to Bitbucket repositories: watched-project discovery, worktree layout and resolution, `AllPullRequestWorktreesRemover` (removes every `<slug>--pr-<n>` folder one by one: closes the open window, runs git removal or deletes the folder without git) and `planRecentProjectsClear` (what the Clear Recent Projects button removes; open projects stay), `ResolvedWorktreeCleanupSelection` and `ResolvedWorktreeCleaner` (background cleanup of the work trees and git links of merged or declined PRs when the Pull Requests loads a repository live), opening local projects, `PullRequestWorktreeRecentProjects` (groups PR worktrees in Recent Projects and forgets removed ones), `RecentProjectsSource` (read side of the IDE Recent Projects list), `PullRequestWorktreePaths` (detects PR work tree folders under the work tree root and maps recent projects to repository slugs), and `WorktreeSourceCheckoutResolver` (finds the source clone of a work tree from its `.git` pointer, the watched mapping, or the projects directory). `checkoutCandidates` and `ProjectsDirectoryEntries` filter out repositories that already have a folder, and `sshCloneUrlFor` picks the SSH clone URL. |
| `review` | Per-project review state kept while a PR worktree is open: viewed files and threads, the worktree PR context, banners, page reloads, and the persisted recently-seen mention users cache (`DiffyKnownUsersCache` / `DiffyKnownUsersState`), `DiffyLocalBranchStateService` (debounced, shared `LocalBranchState` that feeds the orange bar and the editable diff decision), and `WorktreeLocalBehindRemoteBarViewModel` (project-level state, git-change re-checks and the Sync action of the red bar; it works without the `.pr` editor), `WorktreeBehindDestinationBarViewModel` (project-level state of the yellow bar, fed by the `.pr` editor session overview and cleared when the session is disposed; it reloads the page after the remote source or destination branch moves). |
| `settings` | Persisted plugin settings (`DiffySettings`) and `DiffyToolsConfigurable`, the Settings > Tools > Diffy - Bitbucket PR Review page that hosts the settings screen (projects directory, authentication, watched projects, other settings (editable diffs, auto-update main branches), reset). Every control persists its change at once, and each change or closing the page refreshes the tool window tab that is shown. The tool window Settings tab only opens this page and keeps the previous tab selected, without showing any content of its own. `DiffyToolsConfigurable` implements `Configurable.NoScroll`, because the settings screen scrolls by itself and collapses inside the scroll pane the Settings dialog would add. |
| `toolwindow` | `DiffyToolWindowFactory`, the tool window tab ids, and `DiffyToolWindowTabTitle` (the HTML tab title with a counter, in the form the Problems tool window uses). |
| `ui` | `DiffyToolWindowPanel` (the project service that owns the tool window tabs and sets a counter after the Pull Requests and Notifications tab titles, fed by the open count of the Pull Requests header pill and the unread count of `NotificationsViewModel`) and the sub-packages below. |
| `ui/main` | `DiffyCurrentProjectCoordinator` (the non-UI side of the IDE project in the Pull Requests: repository lookup and verification, listing, new pull request form, flow after a created pull request) and the pull request detail views (overview, conversation, changes, history), comment and description editors, reviewer search, and @mention suggestions (`CommentMentionSuggestions`, `CommentMentionSource`). The Overview right column starts with a Tickets card (shown only when `JiraTicketIds` finds Jira ids in the PR title or source branch) that links to `https://{workspace}.atlassian.net/browse/{id}`. |
| `ui/pullrequests` | The shared pull request listing (`PullRequestsViewModel`, filtering, merging of listing sources) used by the Pull Requests (five sources, one project scope dropdown). |
| `ui/otherprojects` | Pull Requests (`PullRequestsLoader`, header, footer) and Workspace - Watched Projects tabs. The Watched Projects tab has a Checkout Project button: `WatchedProjectCheckoutLauncher` reads the Projects Directory, shows `CheckoutProjectDialog` (a search box backed by `CheckoutProjectSearchViewModel`, which debounces the typed text and asks Bitbucket for matches; already checked-out matches are greyed out and not selectable), re-checks the repository, clones it in a background task, then calls `DiffyConfigurationService.registerCheckedOutProject` under the rescan mutex. |
| `ui/recentprojects` | Recent Projects tab: a read-only view of the IDE Recent Projects list, groups included, with search; clicking opens or focuses the project. Rows show the Bitbucket repository avatar (the Watched Projects avatar cache, through `RepoAvatarProvider`) when known, a Remove from Recent Projects button, and for PR work trees a Remove work tree button. Each row has two lines: the name, then the path with the branch to its right. A fixed footer has Clear Recent Projects (empties the list except open projects, no confirmation) and Remove all PR Work Trees. |
| `ui/notifications` | Notifications tab: the persisted notifications in a Compose table, newest first (`NotificationsUiState` builds the rows from `DiffyStoredNotification`s, `NotificationsViewModel` collects `DiffyNotificationsStore.content`, so the table also updates when another IDE process changes the notifications). A row has a selection checkbox (view model state, with a tri-state select all header) that drives the Mark as read and Mark as unread buttons, a type icon, and an event cell: the actor avatar from `AuthorAvatarCache` (URL looked up in the pull request cache, default user icon otherwise), the event message as a title link, and `actor · #id · time · repository`. `NotificationPullRequestOpener` routes the clicks: the title opens the pull request for review through `PullRequestWorktreeOpener.openInBackground`, or on Bitbucket web when it is merged, declined, not found or in another workspace than the configured one; `#id` opens the pull request page; the repository opens the local checkout, else the Bitbucket page. Only `https`/`http` links are opened, and the pull request page is rebuilt from validated `bitbucket.org` link parts. Unread rows have a bold title and an "Unread" content description; the read flag is owned by the plugin, never taken from Bitbucket. The toolbar has persisted Filter out bots (hides rows whose `actorIsBot` is set) and Show only Unread view filters. The tab shows the not-configured link while the plugin is not configured. |
| `ui/pullrequest/*` | PR-specific editors and IDE integration: `editor` (PR virtual file system, file editor, review bar, banners), `create` (new PR editor), `help` (Work Trees help tab), `decline`, `projectView`, `session`, `changes` (worktree changes tool window). The red bar, directly under the blue bar, shows when the local source or destination branch is behind Bitbucket, with a Sync local branch link. The yellow bar, under the red bar, shows when Bitbucket reports that the pull request is behind its destination branch, with a Rebase onto latest with AI link that is hidden while the red bar is visible or Air is missing. While a git rebase runs in the work tree (`WorktreeBehindDestinationBarViewModel.isRebaseInProgress`, from the Git4Idea repository state), the link is replaced by the text "Rebase currently in progress" (`rebaseLinkModeOf`). After a push the view model reloads the page and reads it again twice while the bar is still shown, because Bitbucket can lag. The orange bar marks files whose changes are not in the pull request yet (unpushed commits or uncommitted edits). PR diffs show the editable work tree file on the right side when `HEAD` is at or ahead of the source commit. The editor session reads the Git check in a second request after the overview, on the first load, after an action and on a manual refresh, never from the 30-second poller. The poller re-reads the other checks only while one is pending or a build is running, and the page redraws only when they changed (`MergeChecksTracker` compares them and merges in the Git check; `MergeChecksStateResolver` turns them into the Merge state). |
| `ui/diff` | Inline comment threads and gutter actions in diff and editor views. |
| `ui/air` | Optional integration with the JetBrains Air plugin: `AirCommentSender` builds the prompt for a comment, `AirPullRequestExplainer` builds the "Explain this PR with AI" prompt, `AirPullRequestReviewer` sends the "Review this PR with AI" prompt (built by `AirReviewPullRequestPrompt` in `ui/main` from an `AiPullRequestRequest` and the existing threads mapped in `ReviewPromptComments.kt`; the description block shared with the explain prompt is in `AirPromptParts.kt`), `AirRebasePullRequestPrompt` and `AirPullRequestRebaser` build and send the "Rebase onto latest with AI" prompt, and `AirChatBridge` puts the text into the Air chat input. For the explain and rebase prompts, `AirChatBridge` (`sendToNewChatInput`, with a label for its logs) starts a new thread with the runtime-resolved action id `AgentThreads.MainToolbar.NewThread` and inserts the prompt without submitting it. Before the rebase prompt is built, `AirPullRequestRebaser` writes a backup of `HEAD` through `git/RebaseBackupWriter` (`refs/diffy/backups/pr-<id>/<epochMillis>`, plus `-wip` for uncommitted tracked changes; untracked files are not included, and at most 5 snapshots are kept per pull request). The prompt tells the agent to stop when `HEAD` moved after the backup and to leave `refs/diffy/` alone. A notification shows the backup with a "Copy restore command" action (left out when the prompt went to the clipboard). When the backup fails, the prompt is not sent. A second click while a backup of the same project runs is ignored. These refs are not pushed by `git push`, but `git push --mirror` would push them. `AirChatBridge` only uses Air inputs and actions of the project that triggered the request, and falls back to the clipboard otherwise; `AirPromptInputSelector` holds the selection rule. The only package that touches Air. Air is resolved by name at runtime and is not compiled against, so the plugin works without it. |
| `ui/setup` | The settings screen hosted by the Settings > Tools page (`DiffySettingsScreen`, `DiffySettingsViewModel`). |
| `ui/components` | Reusable Compose components. |
| `ui/worktree` | Worktree dialogs and `PullRequestWorktreeOpener`, the one implementation of "open a pull request in its own work tree" used by the Pull Requests panels and by the REST open path. `ResolvedWorktreeAutoCleanup` removes the work trees of merged or declined PRs after the Pull Requests listed the current project or a watched project live (two repositories at a time, and no Bitbucket request for a repository without local work trees). It also holds `PullRequestWorktreeRemovalLauncher`, the one "remove a PR work tree" flow (guards, confirmation with an uncommitted-changes warning, removal, notifications) shared by the Watched Projects and Recent Projects tabs. `AllPullRequestWorktreesRemovalLauncher` checks the guards and asks once before Remove all PR Work Trees; `DiffyAllWorktreesRemovalService` (application scoped) runs it as a cancellable status bar task that survives closing the starting window and removes the hosting window's work tree last; `PullRequestWorktreeRemovalRegistry` holds the application-wide removal guards. It lives under `ui` because it opens editor tabs and shows notifications. |
| `external` | Browser entry points: `DiffyOpenPullRequestRestService` at `/api/diffy/open` (ping and open), its request validator, and the allowed extension origins (the Chrome Web Store ID, the unpacked development ID, and any `moz-extension://` Firefox origin, see `DiffyExtensionOrigin.kt`). `DiffyBrowserSnapshotRestService` at `/api/diffy/snapshot` (POST only, same origin rule) receives the Chrome or Firefox extension's Bitbucket snapshot, `DiffyBrowserSnapshotParser` validates it, and `DiffyBrowserSnapshotStore` keeps the latest one in memory only; its notification events are persisted (see "Persisted notifications"). Request bodies are never logged, only counts. Requests run on a Netty thread, so work is handed to `ui/worktree`. `DiffyBrowserSnapshotCacheService` collects the store on `Dispatchers.IO` and `DiffyBrowserSnapshotCacheUpdater` folds the snapshot's pull requests into the pull request cache (see "Pull request cache"). |
| `validation` | Input validators for workspace and repository slugs. |

## UI pattern: UiState / ViewModel / Screen

Each screen has three parts:

- `*UiState`: an immutable data class, plus pure derivation functions that can be unit tested.
- `*ViewModel`: owns a `MutableState<UiState>`, runs the orchestration for the screen (loading, refresh generations,
  user actions), and receives its dependencies as constructor parameters (data-source interfaces or lambdas) so it can
  be tested without the IntelliJ platform.
- `*Screen`: a stateless `@Composable` that renders the state and forwards events to the ViewModel.

Example: `PullRequestOverviewUiState` / `PullRequestOverviewViewModel` / `PullRequestOverviewScreen` in `ui/main`.

`*Panel` classes (`DiffyOtherProjectsPanel`, `CheckedOutBranchPanel`) are Swing hosts. They wire
services into ViewModels, switch between not-configured and content cards, and show platform UI that needs a Swing
parent (dialogs, notifications). For example, on the Workspace tabs and the Pull Requests:

- `WatchedProjectsViewModel` runs bind, rescan, and watched-flag changes against a `WatchedProjectsDataSource`.
- `PullRequestsLoader` loads the current project, authored, and watched sources into the shared `PullRequestsViewModel`
  against a `PullRequestsDataSource`; `DiffyCurrentProjectCoordinator` supplies the current project.

`DiffyOtherProjectsPanel` still runs the worktree open, prune, and remove flows itself. They are candidates for the
same extraction. The Watched Projects remove button is the exception that delegates the work: the panel asks for
confirmation, then `DiffyPullRequestDeclineCoordinator` runs `WatchedWorktreeRemover` on its application scope. The
remover closes an open IDE window on the work tree and then removes it, so the removal survives the project closing.
`WatchedWorktreeRemovalOrchestrator` bounds the progress modal to 5 seconds. The removal continues on the application
scope after the modal closes.

## Threading

- HTTP and git calls run on `Dispatchers.IO` inside coroutines launched from the panel's or service's
  `CoroutineScope`.
- Results go back to the EDT through `ApplicationManager.getApplication().invokeLater`. ViewModels take this hand-off
  as an injectable `runOnEdt` parameter, so tests can run it inline.
- Resolving and reopening a comment thread is shown at once and sent to Bitbucket in the background
  (`PullRequestCommentOptimisticChange`, used by `PullRequestConversationViewModel` and `DiffyWorktreePullRequestContext`).
  The thread shows "Resolved" without a resolver name until the next reload. A rejected change restores the previous
  comments, unless a newer snapshot already replaced them. Comment reloads wait while a comment change is in flight, and
  a reload that started before the change is dropped; one reload runs when the change finishes.
- Listings use refresh generations (for example `PullRequestsViewModel.beginRefresh`), so a slow response cannot
  overwrite a newer one.

## HTTP and credentials

- `OkHttpBitbucketPullRequestClient` sends every authenticated GET through one helper (`executeGet`). That helper
  attaches `Authorization: Bearer <token>` only when `BitbucketApiUrlPolicy.isTrustedApiUrl` accepts the URL: HTTPS,
  the default port, and the exact host `api.bitbucket.org`. This guards pagination `next` links, which come from
  response bodies. `OkHttpBitbucketWorkspaceClient` and `OkHttpBitbucketRepositoryClient` apply the same check.
- Avatar images are public CDN URLs and are fetched without the token (`BitbucketAvatarClient`).
- Never log tokens or raw response bodies (see AGENTS.md, Secrets and privacy).

## Pull request cache

- Each pull request is stored once, with the fields the listings show. Listings are stored as snapshots of ordered keys:
  each repository's recent list (`project:`, used for the current project and for every watched project) and the authored
  list (`workspace-authored:`). The `workspace-reviewing:` listing is legacy, written by versions before 1.13.0 only.
- Automatic loads (a tab opened or bound) use a snapshot younger than 60 seconds with no request. A Refresh button
  click (`PullRequestCacheRefresh.Force`) always asks Bitbucket, and the Pull Requests Refresh first re-checks the watched
  projects, forces the current project and authored sources, and uses `IfStale` for the watched projects. A failed request falls back to the last snapshot, silently.
- Every successful read from Bitbucket updates the entry and its fetch time. Merge, decline, approvals, and comment
  counts patch the entry in place. Reviewer and description edits invalidate the listings that contain the pull request.
- Live only, never served from the cache: worktree pruning (`listAllOpenPullRequests`) and the safety checks before a
  worktree is removed or opened.
- Retention: merged or declined entries drop 30 days after closing, untouched open entries after 30 days, and the cache
  holds at most 2000 entries. Entries that a recent snapshot still lists are kept until that snapshot changes.
- The cache belongs to one Bitbucket account. A change of account clears it after two consecutive reads agree on the new
  account. Changing the workspace slug or resetting the plugin clears it too.
- The Chrome extension snapshot feeds the cache (`DiffyBrowserSnapshotCacheUpdater`, started at project open, so it
  runs even when the Notifications tab was never opened). Only pull requests of the configured workspace apply. A cached
  entry is patched only when the snapshot is strictly newer (an equal `updatedOn` may only raise the comment count);
  a patch never moves `lastFetchedAt`. An open pull request that is not cached is inserted, and the insert stamps the
  fetch time as now. A pull request that was in the previous complete snapshot and is missing now has its listings
  invalidated, because it may have been merged or declined. A change reaches an open tab on its next selection or
  Refresh click: the updater only invalidates listings and posts no event.
- The state is an application-level XML file with roaming disabled. Cache services must not run on the event dispatch
  thread, because the write encodes the whole cache.

## Persisted notifications

- `DiffyNotificationsState` is an application-level `PersistentStateComponent` (`bbcloud-notifications.xml`, roaming
  disabled). Each notification is one versioned JSON row (`DiffyStoredNotificationRow`) holding the event, the `unread`
  flag (default `true`), and `changedAt`, the time the flag last changed. The `readState` Bitbucket sends is never stored.
- `DiffyNotificationsRepository` (platform free, unit tested) merges each snapshot in (`mergeSnapshot`: unknown ids are
  added unread, known ids keep their flag, ids missing from the snapshot are kept), keeps at most 2000 notifications by
  evicting the oldest `occurredAt` first (`applyCap`), records the last sync time (the snapshot's `capturedAt`, or the
  receive time when it does not parse), and publishes a `StateFlow`. `DiffyNotificationsStore` is the service in front of
  it. `DiffyBrowserSnapshotCacheService` feeds it for every snapshot, even if the tab was never opened.
- Sharing between IDE processes: the state is reloadable, so when another IDE process of the same product and version
  rewrites the file, the platform calls `loadState`. The repository then merges (`mergeExternal`: union by id, the read
  flag changed last wins) and writes only when the merge adds something, so two IDEs cannot rewrite each other forever.
  Every change schedules a save, so other IDEs see it soon; the platform file watcher can add a delay of a few seconds.
  Different IDE products or versions have separate config directories and do not share notifications.
- New event balloon: `DiffyNotificationsRepository.recordSnapshot` returns how many notifications the snapshot added
  that were never stored (`countNewNotifications`; ids the cap evicts right away do not count). The first sync, when
  nothing was ever synced (also right after a clear), returns 0 so a backlog is not announced. `DiffyNotificationsRecorder`
  (platform free, unit tested) passes a count above zero to `ui/notifications/DiffyNewEventsBalloon`, which shows one
  "X new event notifications from Diffy browser extension" balloon in the `Diffy` group, in one open project (the active
  window, else the first), replaces the previous one, and stays silent without a configured workspace. Its "Open
  Notifications" action opens the tool window on the Notifications tab (`DiffyToolWindowPanel.showNotificationsTab`).
  Reloads from another IDE process and read-flag changes never announce.
- Rows of a newer plugin version are kept untouched and written back.
- Clearing: `DiffyPullRequestCache.clear()` and an account change also clear the notifications (`onCleared`), and the cached workspace repository list, so a
  workspace change and the Reset Plugin button forget them too. The next snapshot refills the list.
- The merged/declined state of a row comes from the latest snapshot, or from the persisted pull request cache when no
  snapshot arrived since the IDE started.

## Authentication (`auth`)

The plugin signs in with Bitbucket OAuth only, and every API request resolves its bearer token through
`DiffyAccessTokenProvider` (implemented by the application service `DiffyAuthService`):

- **OAuth only.** `bearerTokenOrNull()` returns a working OAuth access token, or null when there is no login or it
  stopped working. There is no fallback credential. `DiffyAccessTokenResolver` holds the logic.
- **Proactive refresh.** An OAuth access token within five minutes of expiry is refreshed under a single-flight
  `Mutex`, so concurrent callers cause one refresh. A permanent refresh failure (`invalid_grant` / `invalid_client`)
  clears the OAuth tokens and shows one balloon asking the user to authenticate again. A transient failure keeps the tokens
  and applies a one-minute backoff before retrying.
- **401 retry.** `DiffyBearerRetryAuthenticator` is attached to the authenticated OkHttp clients. After a 401 on a
  trusted Bitbucket API URL it asks the provider for a refreshed token and retries the request once.

The OAuth login itself:

- `DiffyOAuthLoginService` is an application service that owns the one login allowed per IDE; every project's
  settings page observes its `StateFlow` and can cancel it. `DiffyOAuthLoginFlow` is the testable core (PKCE request,
  browser launch, callback wait, token exchange, result page).
- `JdkOAuthCallbackServer` is a short-lived `com.sun.net.httpserver` server bound to `127.0.0.1:42424`. It serves
  `/diffy` (the OAuth redirect, answered with a 302 to a code-free result page) and `/diffy/done` (the result
  page). The OAuth consumer callback URL must be exactly `http://127.0.0.1:42424/diffy`.

The configured gate:

- `DiffyConfigurationService.isConfigured()` requires a workspace slug, an existing projects directory, and a
  credential that `DiffyCredentialValidator` verifies working online with `GET /2.0/user`. The check result is
  cached for five minutes (30 seconds when the check could not reach Bitbucket). When offline, the validator falls
  back to the last known working result so the UI is not locked.

## Tests

- Unit tests live in `src/test/kotlin/com/github/fnunezkanut/bbcloud/`, in the same package as the code under test,
  and carry `@Tag("unit")`.
- HTTP clients are tested with an OkHttp `Interceptor` that captures requests and returns canned responses. No
  network is used.
- ViewModels are tested with fake data sources, `CoroutineScope(Dispatchers.Unconfined)`, and an inline `runOnEdt`.
- `plugin/` holds descriptor and service-constructor checks for `plugin.xml`.
