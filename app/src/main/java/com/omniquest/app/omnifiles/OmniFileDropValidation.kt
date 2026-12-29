package com.omniquest.app.omnifiles

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

internal fun isCurrentFileDropPage(pageId: String, locationId: String, displayedId: String): Boolean =
    pageId == locationId && pageId == displayedId

internal fun canMoveIntoFileFolder(source: String, targetDirectory: String): Boolean {
    val origin = File(source).toPath().normalize()
    val target = File(targetDirectory).toPath().normalize()
    return origin != target && !target.startsWith(origin)
}

internal fun isCrossDeviceFileTransfer(source: String, targetDirectory: String): Boolean =
    source.onPhone() != targetDirectory.onPhone() ||
        (source.onPhone() && source.phoneId() != targetDirectory.phoneId())


internal fun restoreLocalFileMoveWithoutReplacing(from: File, to: File): Boolean {
    val destination = to.toPath()
    if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) return false
    return runCatching { Files.move(from.toPath(), destination) }.isSuccess
}
