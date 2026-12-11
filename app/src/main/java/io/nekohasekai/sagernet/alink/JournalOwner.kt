package io.nekohasekai.sagernet.alink

/** The tracker describes Android owners as a package (occasionally a process) and an optional UID in parentheses. */
internal data class JournalOwner(val packageName: String?, val process: String) {
    companion object {
        private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")

        fun fromTracker(value: String): JournalOwner {
            val process = value.substringBefore(" (").trim()
            val packageName = process.substringBefore(':').takeIf { it == "android" || packagePattern.matches(it) }
            return JournalOwner(packageName, if (packageName == null) process else "")
        }
    }
}
