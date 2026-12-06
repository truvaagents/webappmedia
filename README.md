# webappmedia

Build and test with JDK 21 and Maven 3.6.3 or newer:

```sh
./mvnw -B verify
```

The Maven wrapper selects Maven 3.9.11. With Maven installed, `mvn -B verify` is equivalent.

The existing media directories remain the defaults. Override `webappmedia.audio-location`,
`webappmedia.video-location`, or `webappmedia.kirtan-location` to use a different filesystem layout.

If upgrading an existing H2 1.4 database, back it up, export it with the old H2 version, and
import into a fresh database using the new H2 version before starting the upgraded application.
Do not point the new H2 version at the old database file in place. Preserve the playback records
and verify the `hibernate_sequence` next value is above the imported IDs before allowing writes.
