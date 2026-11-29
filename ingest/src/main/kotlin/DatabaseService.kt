import kotliquery.queryOf
import kotliquery.sessionOf
import java.time.Instant
import javax.sql.DataSource

object DatabaseService {

    private val dataSource: DataSource get() = ClickHouse.dataSource

    fun getCountryStats(): List<Pair<String, Int>> {
        return sessionOf(dataSource).run(
            queryOf(
                // language=SQL
                """
                    SELECT country, COUNT(*) AS count_of_days
                    FROM (
                        SELECT DISTINCT country, toDate(date_time)
                        FROM country_days_tracker_bot.country_days_tracker
                        WHERE country != ''
                    )
                    GROUP BY country
                    ORDER BY COUNT(*) DESC
                """.trimIndent()
            ).map { row ->
                Pair(row.string("country"), row.int("count_of_days"))
            }.asList
        )
    }

    data class Location(
        val latitude: Float,
        val longitude: Float,
        val country: String,
        val locality: String,
        val ts: Instant,
        val ghash: String = "",
        val acc: Int? = null,
    )

    fun getLastLocation(): Location? {
        return sessionOf(dataSource).run(
            queryOf(
                // language=SQL
                """
                    SELECT latitude, longitude, country, locality, toUnixTimestamp(ts) AS ts_epoch, ghash, acc
                    FROM country_days_tracker_bot.country_days_tracker
                    -- ts, not date_time: local wall time runs backwards on a
                    -- westward flight, and ts is the table's sorting key.
                    ORDER BY ts DESC
                    LIMIT 1
                """.trimIndent()
            ).map { row ->
                Location(
                    row.float("latitude"),
                    row.float("longitude"),
                    row.string("country"),
                    row.string("locality"),
                    Instant.ofEpochSecond(row.long("ts_epoch")),
                    row.string("ghash"),
                    row.intOrNull("acc"),
                )
            }.asSingle
        )
    }

    /**
     * Where he has slept lately: the centre of each geohash-7 cell with a night ping
     * (01:00-04:59 local wall time) in the last [days] days. A move to a new apartment or
     * a hotel counts from its first night, with no config; one stray night only hides more.
     */
    fun getSleepPlaces(days: Int = 7): List<Pair<Double, Double>> {
        return sessionOf(dataSource).run(
            queryOf(
                // language=SQL
                """
                    SELECT avg(toFloat64(latitude)) AS lat, avg(toFloat64(longitude)) AS lon
                    FROM country_days_tracker_bot.country_days_tracker
                    WHERE ts >= now() - INTERVAL ? DAY AND toHour(date_time) BETWEEN 1 AND 4
                    GROUP BY ghash
                """.trimIndent(),
                days
            ).map { row -> row.double("lat") to row.double("lon") }.asList
        )
    }

    data class CountrySession(
        val country: String,
        val startDay: java.time.LocalDate,
        val endDay: java.time.LocalDate
    )

    fun getCountrySessions(): List<CountrySession> {
        return sessionOf(dataSource).run(
            queryOf(
                // language=SQL
                """
                    WITH
                        data AS (
                            SELECT DISTINCT
                                toDate(date_time) AS day,
                                country
                            FROM country_days_tracker_bot.country_days_tracker
                            WHERE country != ''
                        ),
                        marked AS (
                            SELECT
                                country,
                                day,
                                lagInFrame(day) OVER (
                                    PARTITION BY country ORDER BY day
                                    ROWS BETWEEN 1 PRECEDING AND CURRENT ROW
                                ) AS prev_same
                            FROM data
                        ),
                        with_sessions AS (
                            SELECT
                                country,
                                day,
                                -- A calendar event covers only strictly-logged days, so
                                -- its span equals the number of logged days — matching the
                                -- /stat count (getCountryStats). Any day without a log for
                                -- the country breaks the run: a new session starts unless
                                -- the previous logged day is exactly the day before.
                                sum(
                                    if(dateDiff('day', prev_same, day) = 1, 0, 1)
                                ) OVER (
                                    PARTITION BY country ORDER BY day
                                    ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                                ) AS session_id
                            FROM marked
                        )
                    SELECT
                        country,
                        toString(MIN(day)) AS start_day,
                        toString(MAX(day)) AS end_day
                    FROM with_sessions
                    GROUP BY country, session_id
                    ORDER BY start_day
                """.trimIndent()
            ).map { row ->
                CountrySession(
                    row.string("country"),
                    java.time.LocalDate.parse(row.string("start_day")),
                    java.time.LocalDate.parse(row.string("end_day"))
                )
            }.asList
        )
    }

    /**
     * The current stay: the last unbroken run of pings in one country, in ts
     * order, and how many local calendar days it covers.
     *
     * It works on pings, not days, so a same-day exit and return breaks it:
     * KUL -> HKT -> KUL on one date leaves three runs (Malaysia, Thailand,
     * Malaysia), and the stay restarts at the landing back -- a day-level
     * query sees Malaysia on every date and never notices. Pings with no
     * country (in flight, ungeocoded) are skipped, so a flight neither breaks
     * nor joins a run by itself. Days with no pings at all don't break a run
     * either, unless the gap is over 30 days.
     */
    fun getCurrentCountryLength(): Pair<String, Int> {
        return sessionOf(dataSource).run(
            queryOf(
                // language=SQL
                """
                    WITH
                        pings AS (
                            SELECT
                                ts,
                                date_time,
                                country,
                                lagInFrame(country) OVER w AS prev_country,
                                lagInFrame(ts) OVER w AS prev_ts
                            FROM country_days_tracker_bot.country_days_tracker
                            WHERE country != ''
                            WINDOW w AS (ORDER BY ts ROWS BETWEEN 1 PRECEDING AND CURRENT ROW)
                        ),
                        runs AS (
                            SELECT
                                date_time,
                                country,
                                sum(if(prev_country != country OR dateDiff('day', prev_ts, ts) > 30, 1, 0)) OVER (
                                    ORDER BY ts ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                                ) AS run
                            FROM pings
                        )
                    SELECT country, toInt32(uniqExact(toDate(date_time))) AS days_in_country
                    FROM runs
                    WHERE run = (SELECT max(run) FROM runs)
                    GROUP BY country
                """.trimIndent()
            ).map { row ->
                Pair(row.string("country"), row.int("days_in_country"))
            }.asSingle
        ) ?: throw IllegalStateException("No country data found in database")
    }

}
