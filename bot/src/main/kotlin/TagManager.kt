import kotliquery.queryOf
import kotliquery.sessionOf
import java.time.Instant

/** Extra channel-title hashtags, in ClickHouse `tags` (see V19 for the delete-by-row scheme). */
object TagManager {

    private fun write(name: String, expiresAt: Instant?, deleted: Boolean) {
        sessionOf(ClickHouse.dataSource).use { session ->
            session.update(
                queryOf(
                    "INSERT INTO country_days_tracker_bot.tags (name, expires_at, is_deleted) " +
                        "SELECT toString(?), if(? = 0, NULL, toDateTime(toInt64(?), 'UTC')), toUInt8(?)",
                    name, expiresAt?.epochSecond ?: 0L, expiresAt?.epochSecond ?: 0L, if (deleted) 1 else 0
                )
            )
        }
    }

    private fun names(activeOnly: Boolean): List<String> = sessionOf(ClickHouse.dataSource).use { session ->
        session.run(
            queryOf(
                "SELECT name FROM country_days_tracker_bot.tags FINAL" +
                    (if (activeOnly) " WHERE expires_at IS NULL OR expires_at > now()" else "") +
                    " ORDER BY name"
            ).map { it.string("name") }.asList
        )
    }

    /** Saves the tag and returns its normalised form, or null when nothing is left of [name]. */
    fun addTag(name: String, expiresAt: Instant? = null): String? {
        val normalized = normalizeTag(name) ?: return null
        write(normalized, expiresAt, deleted = false)
        return normalized
    }

    fun removeTag(name: String): Boolean {
        val normalized = normalizeTag(name) ?: return false
        if (normalized !in names(activeOnly = false)) return false
        write(normalized, null, deleted = true)
        return true
    }

    /** Expired tags are just filtered out; they stay as rows until overwritten. */
    fun getActiveTags(): List<String> = names(activeOnly = true)

    fun clear() {
        names(activeOnly = false).forEach { write(it, null, deleted = true) }
    }

    fun sanitizeForHashtag(value: String): String = LocalityOverrides.sanitizeForHashtag(value)

    private fun normalizeTag(name: String): String? {
        val tag = sanitizeForHashtag(name.removePrefix("#"))
        return if (tag.isEmpty()) null else "#$tag"
    }
}
