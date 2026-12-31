package dev.jpje.rfidmqtt;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Presentation defaults; empty values mean "derive them from the current page".
 */
@ConfigurationProperties(prefix = "lab.ui")
public record LabUiProperties(String wsUrl, String learningUrl, String repositoryUrl) {
}
