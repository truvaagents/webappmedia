# Webappmedia

Requires JDK 21 and Maven 3.6.3 or newer. Build and run the tests with `mvn -B verify`,
then start the app with `java -jar target/webappmedia-0.0.6-SNAPSHOT.jar`.

The media directories still default to `/volume1/music/Arti/`, `/volume1/video/Intranet/`,
and `/volume1/video/Intranet/video_kirtan/`. Override them with `media.audio-location`,
`media.video-location`, and `media.video-kirtan-location`.

## Upgrading an existing playback database

The application keeps the original `video_playback` table, row IDs, timestamps, and
`hibernate_sequence`. The H2 2.x driver cannot directly open an H2 1.4 database file.
Before pointing the upgraded app at existing data, stop the old app, back up the database,
and export it with the **old** H2 JAR. Import into a **new** database with the H2 JAR
resolved by the upgraded app. For the default database and credentials:

```sh
java -cp old-h2.jar org.h2.tools.Script \
  -url 'jdbc:h2:~/test' -user sa -script playback-backup.sql
java -cp new-h2.jar org.h2.tools.RunScript \
  -url 'jdbc:h2:~/test-upgraded' -user sa -script playback-backup.sql -options FROM_1X
```

Set `spring.datasource.url` to `jdbc:h2:~/test-upgraded;DB_CLOSE_ON_EXIT=FALSE`
and check `/playback/records` before switching over. Keep the original database
and export until the upgraded app has been checked. The automated tests cover an
existing schema and row, not conversion of a production H2 file.
