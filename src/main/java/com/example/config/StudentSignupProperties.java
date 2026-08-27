package com.example.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.consent.student-signup")
public class StudentSignupProperties {
    private String version = "student-v1";
    private int minimumAge = 15;

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public int getMinimumAge() { return minimumAge; }
    public void setMinimumAge(int minimumAge) { this.minimumAge = minimumAge; }
}
