package org.rgddallas.media;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
		"spring.datasource.url=jdbc:h2:mem:playback-test",
		"spring.jpa.hibernate.ddl-auto=create-drop",
		"logging.file.name="
})
public class WebappmediaApplicationTests {

	@Test
	public void contextLoads() {
	}

}
