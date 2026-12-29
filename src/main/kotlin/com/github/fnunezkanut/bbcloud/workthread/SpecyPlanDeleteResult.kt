package com.github.fnunezkanut.bbcloud.workthread

import java.io.IOException

/** What [SpecyPlanDeleter.moveToTrash] did with a plan file. */
sealed interface SpecyPlanDeleteResult {
    /** The file is in the Trash. */
    data object Trashed : SpecyPlanDeleteResult

    /** The file was already gone. */
    data object Missing : SpecyPlanDeleteResult

    /** The operating system cannot move this file to the Trash; nothing was deleted. */
    data object TrashUnavailable : SpecyPlanDeleteResult

    /** The path is not a regular file directly in the project's plans folder; nothing was deleted. */
    data object Refused : SpecyPlanDeleteResult

    /** Moving the file to the Trash failed. */
    data class Failed(val exception: IOException) : SpecyPlanDeleteResult
}