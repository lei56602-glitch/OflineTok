package com.oflinetok.app.sources

/** UI visibility only: existing source records are never moved or deleted by hiding. */
internal object SourceVisibility {
    fun allows(id: String, hidden: Set<String>, revealed: Boolean): Boolean = revealed || id !in hidden
    fun belongs(id: String, hidden: Set<String>, privateCinema: Boolean): Boolean = (id in hidden) == privateCinema
    fun afterImport(hidden: Set<String>, oldId: String?, importedIds: Set<String>): Set<String> =
        if (oldId != null && oldId in hidden) (hidden - oldId) + importedIds else hidden
}
