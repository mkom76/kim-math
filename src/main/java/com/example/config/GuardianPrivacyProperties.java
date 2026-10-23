package com.example.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Set;

@Component
@ConfigurationProperties(prefix = "app.privacy.guardian")
@Getter
@Setter
public class GuardianPrivacyProperties {
    /** Service-wide access is opt-in and does not follow academy-admin membership. */
    private Set<Long> operatorTeacherIds = new LinkedHashSet<>();
}
