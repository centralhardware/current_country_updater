import kotliquery.queryOf
import kotliquery.sessionOf

/** Write side of the overrides; the web server reads them via [LocalityOverrides]. */
object LocalityOverrideManager {

    private fun write(from: String, to: String, deleted: Boolean) {
        sessionOf(ClickHouse.dataSource).use { session ->
            session.update(
                queryOf(
                    "INSERT INTO country_days_tracker_bot.locality_overrides (from_locality, to_locality, is_deleted) " +
                        "SELECT toString(?), toString(?), toUInt8(?)",
                    from, to, if (deleted) 1 else 0
                )
            )
        }
    }

    fun addOverride(from: String, to: String) = write(normalize(from), to, deleted = false)

    fun removeOverride(from: String): Boolean {
        val key = normalize(from)
        if (getOverrides().none { it.first == key }) return false
        write(key, "", deleted = true)
        return true
    }

    fun getOverrides(): List<Pair<String, String>> = LocalityOverrides.all()

    private fun normalize(locality: String) = LocalityOverrides.normalize(locality)
}
