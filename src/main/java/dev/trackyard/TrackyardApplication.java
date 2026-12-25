package dev.trackyard;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/** One program with two roles: the API, and (unless switched off) a worker. */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class TrackyardApplication {

    public static void main(String[] args) {
        SpringApplication.run(TrackyardApplication.class, args);
    }
}
