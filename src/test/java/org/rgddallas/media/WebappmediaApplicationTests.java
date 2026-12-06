package org.rgddallas.media;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.rgddallas.media.entity.VideoPlayback;
import org.rgddallas.media.entity.VideoPlaybackRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

@SpringBootTest(properties = {
		"spring.datasource.url=jdbc:h2:mem:webappmedia-tests;DB_CLOSE_ON_EXIT=FALSE",
		"spring.jpa.hibernate.ddl-auto=create-drop",
		"logging.file.name="
})
class WebappmediaApplicationTests {

	@TempDir
	static Path mediaRoot;

	@Autowired
	WebApplicationContext context;

	@Autowired
	VideoPlaybackRepository repository;

	MockMvc mvc;

	@DynamicPropertySource
	static void mediaLocations(DynamicPropertyRegistry registry) {
		registry.add("webappmedia.audio-location", () -> mediaRoot.resolve("audio").toString());
		registry.add("webappmedia.video-location", () -> mediaRoot.resolve("video").toString());
		registry.add("webappmedia.kirtan-location", () -> mediaRoot.resolve("kirtan").toString());
	}

	@BeforeEach
	void setUp() {
		mvc = webAppContextSetup(context).build();
		repository.deleteAll();
	}

	@Test
	void servesStaticIndex() throws Exception {
		mvc.perform(get("/")).andExpect(status().isOk()).andExpect(forwardedUrl("index.html"));
		mvc.perform(get("/index.html")).andExpect(status().isOk())
				.andExpect(content().string(containsString("/api/video2")));
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "/"})
	void playbackEndpointsPreserveSequenceChangesAndRecords(String slash) throws Exception {
		mvc.perform(get("/playback" + slash)).andExpect(status().isOk()).andExpect(content().string("0"));
		mvc.perform(get("/playback/records" + slash)).andExpect(status().isOk()).andExpect(content().json("[]"));
		mvc.perform(put("/playback/set/7" + slash)).andExpect(status().isOk()).andExpect(content().string("1"));
		mvc.perform(put("/playback/set/7" + slash)).andExpect(status().isOk()).andExpect(content().string("7"));
		mvc.perform(put("/playback/next" + slash)).andExpect(status().isOk()).andExpect(content().string("8"));
		mvc.perform(put("/playback/prev" + slash)).andExpect(status().isOk()).andExpect(content().string("7"));
		mvc.perform(get("/playback/records" + slash)).andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").isNumber())
				.andExpect(jsonPath("$[0].fileSequence").value(7))
				.andExpect(jsonPath("$[0].lastPlayed").isString())
				.andExpect(jsonPath("$.length()").value(1));
		mvc.perform(put("/playback/reset" + slash)).andExpect(status().isOk()).andExpect(content().string("1"));
		mvc.perform(get("/playback" + slash)).andExpect(status().isOk()).andExpect(content().string("1"));
		assertThat(repository.findAll()).singleElement().satisfies(playback ->
				assertThat(playback.getLastPlayed()).isBetween(
						LocalDateTime.now().minusDays(2).minusMinutes(1),
						LocalDateTime.now().minusDays(2).plusMinutes(1)));
		mvc.perform(get("/playback/next" + slash)).andExpect(status().isMethodNotAllowed());
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "/"})
	void audioReturnsBytesAndPreservesMissingFileResponse(String slash) throws Exception {
		byte[] audio = {0, 1, 2};
		writeMedia("audio", "sample.track.mp3", audio);
		MediaType audioType = MediaType.parseMediaType("audio/mpeg");
		mvc.perform(get("/api/audio/sample.track" + slash).accept(audioType))
				.andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith(audioType))
				.andExpect(content().bytes(audio));
		mvc.perform(get("/api/audio/missing" + slash).accept(audioType))
				.andExpect(status().isBadRequest()).andExpect(content().string("File Not Found"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "/"})
	void dailyVideoAdvancesOnceAndFallsBackToFirstVideo(String slash) throws Exception {
		byte[] video = {3, 4, 5};
		byte[] first = {6, 7};
		writeMedia("video", "002_daily.mp4", video);
		writeMedia("video", "001_first.mp4", first);
		savePlayback(2L);

		mvc.perform(get("/api/video2" + slash).accept(MediaType.APPLICATION_OCTET_STREAM))
				.andExpect(status().isOk()).andExpect(content().bytes(video));
		mvc.perform(get("/api/video2" + slash).accept(MediaType.APPLICATION_OCTET_STREAM))
				.andExpect(status().isOk()).andExpect(content().bytes(video));
		assertThat(repository.findAll()).singleElement()
				.satisfies(playback -> assertThat(playback.getFileSequence()).isEqualTo(3L));

		repository.deleteAll();
		savePlayback(99L);
		mvc.perform(get("/api/video2" + slash).accept(MediaType.APPLICATION_OCTET_STREAM))
				.andExpect(status().isOk()).andExpect(content().bytes(first));
		assertThat(repository.findAll()).singleElement()
				.satisfies(playback -> assertThat(playback.getFileSequence()).isEqualTo(99L));
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "/"})
	void kirtanStreamsMedia(String slash) throws Exception {
		byte[] video = {8, 9};
		writeMedia("kirtan", "sample.mov", video);
		mvc.perform(get("/api/video-kirtan" + slash).accept(MediaType.APPLICATION_OCTET_STREAM))
				.andExpect(status().isOk()).andExpect(content().bytes(video));
		mvc.perform(get("/api/video-kirtan" + slash).accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isNotAcceptable());
	}

	private void writeMedia(String directory, String fileName, byte[] content) throws Exception {
		Path folder = Files.createDirectories(mediaRoot.resolve(directory));
		Files.write(folder.resolve(fileName), content);
	}

	private void savePlayback(long sequence) {
		VideoPlayback playback = new VideoPlayback();
		playback.setFileSequence(sequence);
		playback.setLastPlayed(LocalDateTime.now().minusDays(2));
		repository.save(playback);
	}
}
