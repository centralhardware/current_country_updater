
/** The web server process: everything HTTP, no Telegram. */
fun main() {
    // The database is a Kotlin object, so its Flyway migrations would only run
    // on first use. Touch it now so migrations apply, and failures show, at startup.
    ClickHouse.dataSource
    LocationStore.localityResolver = LocalityOverrides::resolve
    WebService.start(IngestConfig.PORT)
}
