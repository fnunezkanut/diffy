Write a pull request description for the changes below.

Rules:
- Write concise Markdown.
- Start with one short summary paragraph, then a short bullet list of the notable changes. Omit the list when one sentence says it all.
- Describe what changed, and why only when the diff or the commits show it. Do not invent reasons, ticket numbers or names.
- Do not repeat the title as a heading.
- Answer with the description only: no code fence around it, no label such as "Description:".
- Do not use any tools and do not read or change any files; everything you need is below.

Title: {{TITLE}}
Source branch: {{SOURCE_BRANCH}}
Destination branch: {{DESTINATION_BRANCH}}

Commits (subjects):
{{COMMITS}}

Changed files (git diff --name-status):
{{CHANGED_FILES}}

Diff{{TRUNCATED_NOTE}}:
{{DIFF}}
