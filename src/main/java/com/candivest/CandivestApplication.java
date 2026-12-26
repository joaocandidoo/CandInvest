package com.candivest;

import com.candivest.domain.config.AiProperties;
import com.candivest.domain.config.ThesisConfig;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties({ThesisConfig.class, AiProperties.class})
public class CandivestApplication {

    public static void main(String[] args) {
        SpringApplication.run(CandivestApplication.class, args);
    }
}
