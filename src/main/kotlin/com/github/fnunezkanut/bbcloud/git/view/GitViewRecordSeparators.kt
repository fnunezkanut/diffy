package com.github.fnunezkanut.bbcloud.git.view

/**
 * The control characters the git view asks git to put between records and fields of its formatted output. Commit
 * subjects and author names can contain tabs, pipes and newlines, but git rejects these two bytes in identities and
 * they practically never appear in subjects.
 */
internal object GitViewRecordSeparators {
    /** `%x1e` in a `git log` format, `%1e` in a `for-each-ref` format. */
    const val RECORD: Char = '\u001e'

    /** `%x1f` in a `git log` format, `%1f` in a `for-each-ref` format. */
    const val FIELD: Char = '\u001f'
}