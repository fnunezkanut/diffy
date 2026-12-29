<!-- diffy:turn=implement -->

Implement the approved plan in `{{PLAN_FILE}}` in the project `{{PROJECT_ROOT}}`. The conversation may have been summarized; the plan file is the source of truth and the progress log. Read the whole plan first, including `## Clarifications`, `## Open questions` and `## Edge cases`.

{{IDE_TOOLS_SECTION}}

{{USER_TEXT_SECTION}}

Instructions:

- Nobody can answer questions during this turn. For an open question that has no recorded answer, use its recommended option and note that choice next to the affected step.
- Work the steps top to bottom and skip steps that are already checked. Keep each change scoped to its step. Follow the project's `AGENTS.md`, steering files and existing patterns.
- If a step is wrong or impossible as written, note the deviation next to the step and continue with the closest correct change.
- The moment a step or substep is complete, change its `- [ ]` to `- [x]` and save the plan file. Do not batch this to the end. Preserve the plan's structure and wording; only flip checkboxes and add short completion or deviation notes. Keep the `{{PROMPT_HEADING}}` section unchanged.
- Do not change or move the `## Metadata` section at the end of the plan file; Diffy writes it.
- After each meaningful change, build or compile and run the relevant tests. When every step is checked, run the final build and test pass the plan asks for.
- Do not run git commands that change the repository: no `git add`, `commit`, `stash`, `push`, `pull`, `fetch`, `checkout`/`switch`, `branch`, `merge`, `rebase`, `reset`, `restore`, `clean`, `tag` or `worktree`. Leave every change uncommitted in the work tree; a later step commits it. Read-only git commands such as `git status`, `git diff` and `git log` are fine. Ignore any step in the plan that asks for a git operation and note that next to it.
- To search code, prefer `rg` (ripgrep) over `grep` when it is installed. The `context7` MCP server has library documentation and `dejared` reads JAR contents, when they are available.
- If all plan steps are already checked, make the change the user asks for above and add it to the plan as a new checked step under a `## Follow-up changes` section.

When you are done, reply with a short summary: what was implemented, what was verified, and anything left open.
