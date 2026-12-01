package org.rgddallas.media;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.rgddallas.media.entity.VideoPlayback;
import org.rgddallas.media.entity.VideoPlaybackRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"spring.datasource.url=jdbc:h2:mem:playback-regression;DB_CLOSE_DELAY=-1",
		"spring.sql.init.mode=always",
		"spring.sql.init.schema-locations=classpath:legacy-playback-schema.sql",
		"spring.jpa.hibernate.ddl-auto=validate",
		"logging.file.name="
})
class WebappmediaApplicationTests {

	@TempDir
	static Path mediaDir;

	@DynamicPropertySource
	static void mediaLocations(DynamicPropertyRegistry registry) {
		registry.add("media.audio-location", () -> mediaDir.resolve("audio").toString());
		registry.add("media.video-location", () -> mediaDir.resolve("video").toString());
		registry.add("media.video-kirtan-location", () -> mediaDir.resolve("kirtan").toString());
	}

	@LocalServerPort
	private int port;

	@Autowired
	private VideoPlaybackRepository playbackRepository;

	@Autowired
	private JdbcTemplate jdbc;

	private final HttpClient client = HttpClient.newHttpClient();

	@BeforeEach
	void clearPlayback() {
		playbackRepository.deleteAll();
	}

	@Test
	void emptyPlaybackIsZeroWithOrWithoutTrailingSlash() throws Exception {
		assertThat(get("/playback")).isEqualTo("0");
		assertThat(get("/playback/")).isEqualTo("0");
		assertThat(get("/playback/records")).isEqualTo("[]");
	}

	@ParameterizedTest
	@ValueSource(strings = {"/reset", "/next/", "/prev", "/set/42/"})
	void mutationsOnEmptyDatabaseInitializeToOne(String route) throws Exception {
		LocalDateTime before = LocalDateTime.now().minusDays(2);
		assertThat(request("PUT", "/playback" + route, 200).body()).isEqualTo("1");
		assertThat(get("/playback/")).isEqualTo("1");
		assertThat(playbackRepository.findAll()).singleElement().satisfies(row -> {
			assertThat(row.getId()).isGreaterThanOrEqualTo(100L);
			assertThat(row.getLastPlayed()).isBetween(before, LocalDateTime.now().minusDays(2));
		});
	}

	@Test
	void legacyPlaybackRowKeepsItsIdAndSupportsAllMutations() throws Exception {
		LocalDateTime played = LocalDateTime.of(2020, 5, 21, 12, 30, 45);
		insertLegacyRow(7L, played);

		var existing = JsonPath.parse(get("/playback/records/"));
		assertThat(existing.read("$[0].id", Long.class)).isEqualTo(41L);
		assertThat(existing.read("$[0].fileSequence", Long.class)).isEqualTo(7L);
		assertThat(existing.read("$[0].lastPlayed", String.class)).isEqualTo("2020-05-21T12:30:45");
		assertThat(get("/playback")).isEqualTo("7");

		assertThat(request("PUT", "/playback/next", 200).body()).isEqualTo("8");
		assertThat(request("PUT", "/playback/prev/", 200).body()).isEqualTo("7");
		assertThat(request("PUT", "/playback/reset/", 200).body()).isEqualTo("1");
		LocalDateTime before = LocalDateTime.now().minusDays(2);
		assertThat(request("PUT", "/playback/set/42", 200).body()).isEqualTo("42");
		assertThat(get("/playback/")).isEqualTo("42");

		assertThat(playbackRepository.findAll()).singleElement().satisfies(row -> {
			assertThat(row.getId()).isEqualTo(41L);
			assertThat(row.getFileSequence()).isEqualTo(42L);
			assertThat(row.getLastPlayed()).isBetween(before, LocalDateTime.now().minusDays(2));
		});
	}

	@Test
	void staticPageAndMediaRoutesStillServeContent() throws Exception {
		writeMedia("audio", "sample.mp3", "audio fixture");
		writeMedia("kirtan", "sample.mov", "kirtan fixture");

		assertThat(get("/")).contains("<audio controls>", "<video");
		for (String suffix : new String[]{"", "/"}) {
			var audio = request("GET", "/api/audio/sample" + suffix, 200);
			assertThat(audio.body()).isEqualTo("audio fixture");
			assertThat(audio.headers().firstValue("Content-Type")).hasValue("audio/mpeg");
			assertThat(get("/api/video-kirtan" + suffix)).isEqualTo("kirtan fixture");
		}
		assertThat(request("GET", "/api/audio/missing", 400).body()).isEqualTo("File Not Found");
	}

	@Test
	void videoUsesNextSequenceThenReplaysTheSameFile() throws Exception {
		writeMedia("video", "01_first.mp4", "first video");
		writeMedia("video", "02_second.mp4", "second video");
		writeMedia("video", "03_third.mp4", "third video");
		insertLegacyRow(2L, LocalDateTime.now().minusDays(1));

		assertThat(get("/api/video2")).isEqualTo("second video");
		VideoPlayback updated = playbackRepository.findById(41L).orElseThrow();
		assertThat(updated.getFileSequence()).isEqualTo(3L);
		assertThat(updated.getLastPlayed().toLocalDate()).isEqualTo(LocalDateTime.now().toLocalDate());

		assertThat(get("/api/video2/")).isEqualTo("second video");
		assertThat(get("/playback/")).isEqualTo("3");
	}

	@Test
	void missingVideoSequenceFallsBackToOneWithoutOverwritingPlayback() throws Exception {
		writeMedia("video", "01_first.mp4", "first video");
		LocalDateTime played = LocalDateTime.now().minusDays(1).withNano(0);
		insertLegacyRow(99L, played);

		assertThat(get("/api/video2")).isEqualTo("first video");
		VideoPlayback row = playbackRepository.findById(41L).orElseThrow();
		assertThat(row.getFileSequence()).isEqualTo(99L);
		assertThat(row.getLastPlayed()).isEqualTo(played);
	}

	private void insertLegacyRow(long sequence, LocalDateTime played) {
		jdbc.update("insert into video_playback (id, file_sequence, last_played) values (?, ?, ?)",
				41L, sequence, played);
	}

	private void writeMedia(String directory, String name, String content) throws IOException {
		Files.writeString(Files.createDirectories(mediaDir.resolve(directory)).resolve(name), content);
	}

	private String get(String path) throws Exception {
		return request("GET", path, 200).body();
	}

	private HttpResponse<String> request(String method, String path, int status) throws Exception {
		var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.method(method, HttpRequest.BodyPublishers.noBody())
				.build();
		var response = client.send(request, HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).as("%s %s: %s", method, path, response.body()).isEqualTo(status);
		return response;
	}

}
