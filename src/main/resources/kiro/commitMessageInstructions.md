Write a git commit message for the staged changes below.

Rules:
- Use 2 to 5 short, terse sentences in total.
- The first sentence is a summary line of at most 72 characters in the imperative mood, without a trailing period.
- Then one blank line, then the remaining 1 to 4 sentences as one paragraph.
- Describe what changed, and why only when the diff shows it. Do not invent reasons, issue numbers or names.
- Answer with the commit message only: plain text, no Markdown, no code fences, no quotes, no bullet lists, no label such as "Commit message:".
- Do not use any tools and do not read or change any files; everything you need is below.

Staged files (git diff --cached --name-status):
{{STAGED_FILES}}

Staged diff{{TRUNCATED_NOTE}}:
{{STAGED_DIFF}}
