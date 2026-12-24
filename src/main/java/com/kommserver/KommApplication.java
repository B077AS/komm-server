package com.kommserver;

import com.kommserver.bootstrap.PreBootActivation;
import com.kommserver.config.DataDir;
import com.kommserver.config.ReadyMarker;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.Locale;

@EnableScheduling
@SpringBootApplication(exclude = {
		UserDetailsServiceAutoConfiguration.class
})
public class KommApplication {
	public static void main(String[] args) {
		shareProcessorFairly();
		Locale.setDefault(Locale.ENGLISH);
		DataDir.init();
		ReadyMarker.clear();
		PreBootActivation.run();
		SpringApplication.run(KommApplication.class, args);
	}

	/**
	 * Virtual threads run on as many real ones as there are processors, and unlike real ones they are never interrupted
	 * to let others run. On a one-processor VPS a single long computation would hold up everybody's pings and messages;
	 * with a few real threads the operating system divides the processor between them. Must run before the first virtual
	 * thread is started; an explicit setting is respected.
	 */
	private static void shareProcessorFairly() {
		String key = "jdk.virtualThreadScheduler.parallelism";
		if (System.getProperty(key) == null) {
			System.setProperty(key, String.valueOf(Math.max(4, Runtime.getRuntime().availableProcessors())));
		}
	}
}
