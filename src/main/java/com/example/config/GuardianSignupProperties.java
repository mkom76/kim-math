package com.example.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.consent.guardian-signup")
public class GuardianSignupProperties {
    private String version = "guardian-v1";
    private int invitationTtlDays = 7;

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public int getInvitationTtlDays() { return invitationTtlDays; }
    public void setInvitationTtlDays(int invitationTtlDays) { this.invitationTtlDays = invitationTtlDays; }
}
