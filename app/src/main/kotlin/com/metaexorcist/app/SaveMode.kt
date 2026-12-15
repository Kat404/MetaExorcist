package com.metaexorcist.app

/**
 * The two save modes of spec S7 of `odd/tasks/core-and-app.md`: a cleaned copy next to the original,
 * or replacing the original itself. Only [COPY] has a UI in this unit; [REPLACEMENT] exists here
 * because the consent policy (S9) has to reject a saved omission for it.
 */
enum class SaveMode {
    COPY,
    REPLACEMENT;

    /**
     * Whether the destination is a folder the user has to pick. Replacement acts only on the files
     * the user already chose (S10), so it never asks for a folder nor walks one.
     */
    val asksForFolder: Boolean
        get() = this == COPY
}
