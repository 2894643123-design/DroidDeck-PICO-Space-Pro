package com.droiddeck.launcher.core

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal fun File.replaceSibling(destination: File) {
    require(parentFile == destination.parentFile)
    Files.move(toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}
