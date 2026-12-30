# Diffy - Bitbucket PR Review

![diffy](docs/diffy.jpeg)

![plugin icon](docs/icon16.png) **Diffy - Bitbucket PR Review**. Seamless Bitbucket Cloud PR reviews inside your JetBrains IDE.

* [Install **Diffy - Bitbucket PR Review** from the JetBrains Marketplace](https://plugins.jetbrains.com/plugin/35502-diffy--bitbucket-pr-review)

Optionally there are a couple of browser extensions to enhance this plugin:
* [Install Firefox Extension](https://addons.mozilla.org/addon/diffy-bitbucket-pr-review/) - [more info](diffy-chrome-ext/README.md)
* [Chrome Extension](https://chromewebstore.google.com/detail/diffy-bitbucket-pr-review/pkeoedpgepmldoikeedkchmhkgjpelln) - [more info](diffy-chrome-ext/README.md) 

They permit one to launch PR reviews with Diffy in IntelliJ straight from Bitbucket.org, clone a repository into IntelliJ from the bitbucket.org Clone dialog (**Clone in IntelliJ**), and sync notifications.


## Main features

Review Bitbucket Cloud pull requests without leaving your JetBrains IDE and its tooling. Each PR opens in its own [work tree](docs/worktrees.md) window, with inline comments, diffs, and AI review.

### Find and triage pull requests
* **Diffy - Bitbucket PR Review tool window**: triage pull requests from the IDE instead of the browser.
  * **Pull Requests tab**: PRs from the current repository, your own PRs, and your watched projects in one list. Filter by author, assignee, or project, or start a new PR.
  * **Watched Projects tab**: choose which repositories feed the Pull Requests tab, or clone a workspace repository over SSH with **Checkout Project**.
  * **Recent Projects tab**: IDE recent projects and PR Work Trees in one list.
  * **Notifications tab**: Bitbucket notifications captured by the [Chrome](https://github.com/fnunezkanut/diffy/tree/main/diffy-chrome-ext) or [Firefox](https://github.com/fnunezkanut/diffy/tree/main/diffy-firefox-ext) extension, newest first.
* **PR Kanban**: a **`kanban.pr`** board with Draft, Pending Review, Requires Changes, and Resolved columns. Drag cards between Draft and the review columns to change draft status.

### Review a pull request
* **PR Work Trees**: each PR opens in its own window on a separate git [work tree](docs/worktrees.md), leaving your main checkout untouched.
* **PR editor tab**: each PR opens as a **`<prNum>.pr`** tab with line-change stats and buttons to merge, approve, toggle draft, or decline.
* **Activity timeline**: commits, approvals, tasks, builds, and comment threads in time order. Comment on the PR or reply in any thread. Add tasks to comment threads.
* **PR Changes tool window**: every file in the diff, opened in the editor or a diff view.
* **Modified File View and Diff View**: read and add inline comments, see line counts, and mark files as reviewed.
* **Rendered Markdown diff**: changed Markdown files render side by side, with optional line wrapping.
* **Comment images**: upload an image from the comment editor to the repository Downloads. Downloads images show inline in comments and descriptions.

### AI review with JetBrains Air (requires the Air plugin)
* **Send this comment to Air**: copies a comment and its file location into the Air chat.
* **Review this PR with AI**: starts an Air chat with a code review prompt that honors the target branch's `codereview.md`, skips points already raised in unresolved comments, and ends in a verdict.
* **Explain this PR with AI**: starts an Air chat that explains the PR with Mermaid diagrams.

### Plan -> PR with Kiro CLI (requires kiro-cli)
* **Specy**: the **Specy: Plan -> Build with Kiro** panel on the right side of the IDE, also opened by the Plan -> PR button in the Pull Requests tab. It is offered in every project once `kiro-cli` is set up, and opens straight on the plan prompt
* **Plan, clarify and implement**: type what you want and press Enter; kiro-cli writes the plan to `.agents/plans/<yyyymmdd-hhmmss>.plan.md` and asks its clarifying questions in the same turn, while Specy shows its thinking, tool calls and messages. Answer or ask for changes in the prompt as often as you like (**Clarify** opens the questions in a modal where you pick an option or type your own answer, and fills the prompt with them), then click **Build Plan**:
* **Continue existing sessions**: when Specy opens on an empty plan it lists the Markdown files in `.agents/plans/`, newest first; double-click one to continue it and its kiro-cli session, or move it to the Trash with its trash icon. **New Plan** in the Specy title bar starts over.

### Git tools
* **Visual Git**: a **`visual.git`** tab and tool window with the commit graph, branches, remotes, tags, stashes, rebase backups (with rollback), and work trees. Stage, unstage, or discard whole files or single hunks, and squash commits.
* **Branch Work Trees**: right-click a local branch in Visual Git and choose **Attach to Work Tree** to open it in its own [work tree](docs/worktrees.md) window.
* **`.worktreeinclude` files**: new PR and branch work trees copy the local files it matches, such as run configurations and `.env` files.
* **Diff this file against main**: on a feature branch, right-click a file or its tab to compare it with main.
* **Create Pull Request**: set branches, title, description, and reviewers, then open the new PR in a work tree window.

### Sign-in
* **Secure sign-in**: OAuth to Bitbucket Cloud, with tokens stored by the IDE.

## Notice
This project is not affiliated, associated, authorized, endorsed by, or in any way officially connected with Atlassian, or any of its subsidiaries or its affiliates.

## Changelog
[Changelog](CHANGELOG.md)


## Contributions

Pull requests and forks are welcome :)

Leave any feedback on [Issues page](https://github.com/fnunezkanut/diffy/issues) but please keep in mind this is a **free** plugin maintained on free time, with the selfish aim of helping myself review pull requests faster.
In some cases Atlassian *public* apis are lacking so feature parity with web version is hard to reach. 
This plugin is not for the hosted version of Bitbucket and only works with Bitbucket Cloud apis.


## Plugin Development

### Requirements

- **JDK 25.** The build uses `jvmToolchain(25)`, matching the JetBrains Runtime bundled with IntelliJ IDEA 2026.3. [`.sdkmanrc`](.sdkmanrc) pins `java=25.0.4-amzn`; run `sdk env` to switch to it.
- **Gradle 9.9.4.** Provided by the Gradle wrapper (`./gradlew`), so no separate install is needed. It is also pinned in `.sdkmanrc`.
- **IntelliJ IDEA 2026.3 (build `263.7307.200`) and newer**

### Build

See [ARCHITECTURE.md](ARCHITECTURE.md) for how the source is organized.

```bash
./gradlew build
```

Unit tests use **JUnit Jupiter 6.1.3** and Kotest assertions, with the `@Tag("unit")` annotation—not JUnit 4. `./gradlew build` runs them through Gradle’s `check` lifecycle (after the formatter on local machines) and runs `buildPlugin`, which produces the installable plugin at `build/distributions/bbcloud-<version>.zip`. The first build downloads IntelliJ IDEA 2026.3 into the Gradle cache, so it takes a while.

`./gradlew buildPlugin` is equivalent to the packaging step alone if you only need the ZIP after a prior compile.

To check binary compatibility with 2026.3 and newer IDE releases (including EAPs), run the JetBrains Plugin Verifier:

```bash
./gradlew verifyPlugin
```

The first run downloads several IDE builds. Reports are written to `build/reports/pluginVerifier`.

### Linting

Kotlin style is enforced with [ktlint](https://pinterest.github.io/ktlint/latest/) via the [Kotlinter](https://github.com/jeremymailen/kotlinter-gradle) Gradle plugin. Rule overrides live in [`.editorconfig`](.editorconfig).

```bash
./gradlew lint        # check only (alias for lintKotlin)
./gradlew format      # auto-format (alias for formatKotlin)
```

On a local machine, `./gradlew build` runs the formatter first, then compile and tests. In CI (`CI` or `JENKINS_URL` set), lint violations fail the build. The `build` task also runs `lintKotlin` through Gradle’s `check` lifecycle.

### Test in IntelliJ

#### Your own IDE

1. Build the plugin with `./gradlew build`.
2. In IntelliJ IDEA, open **Settings > Plugins**, click the gear icon, and choose **Install Plugin from Disk...**.
3. Select the zip from `build/distributions` and restart the IDE if prompted.

Always install the zip, not a jar from `build/libs`. The jars there contain only the plugin classes, without bundled libraries such as OkHttp, and fail at runtime with `NoClassDefFoundError`.


### Troubleshooting

IntelliJ > Help > Show Log in Finder > open `idea.log`

Logs for this plugin appear under the `com.github.fnunezkanut.bbcloud` namespace (`bbcloud` was the initial short name for this plugin)
