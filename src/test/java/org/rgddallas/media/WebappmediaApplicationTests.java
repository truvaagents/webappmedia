package org.rgddallas.media;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.rgddallas.media.entity.VideoPlayback;
import org.rgddallas.media.entity.VideoPlaybackRepository;
import org.rgddallas.media.web.rest.MediaResource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"spring.datasource.url=jdbc:h2:mem:webappmedia-test;DB_CLOSE_DELAY=-1",
		"spring.jpa.hibernate.ddl-auto=create-drop",
		"logging.file.name="
})
class WebappmediaApplicationTests {

	@LocalServerPort
	private int port;

	@Autowired
	private VideoPlaybackRepository repository;

	@MockitoSpyBean
	private MediaResource media;

	@TempDir
	private Path mediaDirectory;

	@BeforeEach
	void clearRecords() {
		repository.deleteAll();
	}

	@Test
	void playbackStartsEmpty() throws Exception {
		assertText("GET", "/playback", "0");
		assertText("GET", "/playback/records", "[]");
	}

	@Test
	void playbackMutationsPreserveSequenceAndResponseBodies() throws Exception {
		assertText("PUT", "/playback/set/9", "1"); // A first mutation creates sequence 1.
		assertText("PUT", "/playback/next", "2");
		assertText("PUT", "/playback/prev", "1");
		assertText("PUT", "/playback/set/9", "9");
		assertText("GET", "/playback/", "9");
		assertText("PUT", "/playback/reset", "1");
		assertText("GET", "/playback", "1");
		assertThat(request("GET", "/playback/reset", "*/*", HttpResponse.BodyHandlers.discarding()).statusCode())
				.isEqualTo(405);
	}

	@Test
	void playbackRecordsExposeNumericIdsAndIsoLocalDates() throws Exception {
		VideoPlayback playback = new VideoPlayback();
		playback.setFileSequence(7L);
		playback.setLastPlayed(LocalDateTime.of(2024, 1, 2, 3, 4, 5));
		VideoPlayback saved = repository.save(playback);

		var response = request("GET", "/playback/records", "application/json", HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Content-Type")).hasValue("application/json");
		var json = JsonPath.parse(response.body());
		assertThat(json.read("$[0].id", Long.class)).isEqualTo(saved.getId());
		assertThat(json.read("$[0].fileSequence", Long.class)).isEqualTo(7L);
		assertThat(json.read("$[0].lastPlayed", String.class)).isEqualTo("2024-01-02T03:04:05");
	}

	@Test
	void audioReturnsMediaBytesAndMimeType() throws Exception {
		byte[] audio = {1, 2, 3};
		Files.write(mediaDirectory.resolve("track.mp3"), audio);
		doAnswer(call -> media.getFileStreamAsByteArray(mediaDirectory.toString(), "track", MediaResource.MP3_EXTN))
				.when(media).getFileStreamAsByteArray(MediaResource.AUDIO_LOCATION, "track", MediaResource.MP3_EXTN);

		var response = request("GET", "/api/audio/track", "audio/mpeg", HttpResponse.BodyHandlers.ofByteArray());
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Content-Type")).hasValue("audio/mpeg");
		assertThat(response.body()).containsExactly(audio);
	}

	@Test
	void audioPreservesMissingFileAndIoErrorResponses() throws Exception {
		doAnswer(call -> media.getFileStreamAsByteArray(mediaDirectory.toString(), "missing", MediaResource.MP3_EXTN))
				.when(media).getFileStreamAsByteArray(MediaResource.AUDIO_LOCATION, "missing", MediaResource.MP3_EXTN);
		doThrow(new IOException("simulated read error"))
				.when(media).getFileStreamAsByteArray(MediaResource.AUDIO_LOCATION, "unreadable", MediaResource.MP3_EXTN);

		var notFound = request("GET", "/api/audio/missing", "audio/mpeg", HttpResponse.BodyHandlers.ofString());
		assertThat(notFound.statusCode()).isEqualTo(400);
		assertThat(notFound.body()).isEqualTo("File Not Found");
		var ioError = request("GET", "/api/audio/unreadable", "audio/mpeg", HttpResponse.BodyHandlers.ofString());
		assertThat(ioError.statusCode()).isEqualTo(500);
		assertThat(ioError.body()).isEqualTo("Internal Server Error");
	}

	@Test
	void videoStreamsTodaysFileWithoutAdvancingOnRepeat() throws Exception {
		assertText("PUT", "/playback/reset", "1");
		byte[] video = {4, 5, 6};
		Files.write(mediaDirectory.resolve("001_fixture.mp4"), video);
		String pattern = "[0]*1_.*";
		doAnswer(call -> media.getFileAsInputStream(mediaDirectory.toString(), pattern, MediaResource.MP4_EXTN))
				.when(media).getFileAsInputStream(MediaResource.VIDEO_LOCATION, pattern, MediaResource.MP4_EXTN);

		assertVideo(video);
		assertText("GET", "/playback", "2");
		assertVideo(video);
		assertText("GET", "/playback", "2");
	}

	private void assertVideo(byte[] video) throws Exception {
		var response = request("GET", "/api/video2", "application/octet-stream", HttpResponse.BodyHandlers.ofByteArray());
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.body()).containsExactly(video);
	}

	private void assertText(String method, String path, String body) throws Exception {
		var response = request(method, path, "*/*", HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.body()).isEqualTo(body);
	}

	private <T> HttpResponse<T> request(String method, String path, String accept, HttpResponse.BodyHandler<T> handler)
			throws IOException, InterruptedException {
		var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.timeout(Duration.ofSeconds(5))
				.header("Accept", accept)
				.method(method, HttpRequest.BodyPublishers.noBody())
				.build();
		try (var client = HttpClient.newHttpClient()) {
			return client.send(request, handler);
		}
	}

}
