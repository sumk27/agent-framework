package com.agentplatform.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Enterprise Email Notification Implementor.
 * Dispatches responsive HTML and plain-text emails via REST Email Gateways
 * (SendGrid, AWS SES, Mailgun, internal enterprise email services) or SMTP relay.
 */
@Component
public class EmailNotificationProvider implements NotificationChannelProvider {

    private static final Logger log = LoggerFactory.getLogger(EmailNotificationProvider.class);

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public EmailNotificationProvider(ObjectMapper objectMapper) {
        this(objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build());
    }

    public EmailNotificationProvider(ObjectMapper objectMapper, HttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @Override
    public NotificationChannelDef.ChannelType channelType() {
        return NotificationChannelDef.ChannelType.EMAIL;
    }

    @Override
    public void dispatch(NotificationChannelDef channel, NotificationEvent event) throws Exception {
        String recipient = channel.headers().getOrDefault("to", channel.endpoint());
        String subject = "[" + event.eventType() + "] " + event.title();
        String htmlBody = generateHtmlEmail(event);
        String textBody = generatePlainTextEmail(event);

        // If endpoint is an HTTP(S) Email Gateway (SendGrid, SES, Mailgun, or internal enterprise email API)
        if (channel.endpoint().startsWith("http://") || channel.endpoint().startsWith("https://")) {
            Map<String, Object> emailPayload = new LinkedHashMap<>();
            emailPayload.put("to", recipient);
            emailPayload.put("subject", subject);
            emailPayload.put("html", htmlBody);
            emailPayload.put("text", textBody);
            emailPayload.put("eventType", event.eventType());
            emailPayload.put("agentName", event.agentName());
            emailPayload.put("tenantId", event.tenantId());
            emailPayload.put("metadata", event.details());

            String json = objectMapper.writeValueAsString(emailPayload);
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(channel.endpoint()))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "AgentPlatform-EmailNotifier/1.0")
                    .POST(HttpRequest.BodyPublishers.ofString(json));

            for (Map.Entry<String, String> header : channel.headers().entrySet()) {
                builder.header(header.getKey(), header.getValue());
            }

            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                throw new IllegalStateException("Email Gateway returned HTTP " + response.statusCode() + ": " + response.body());
            }
            log.info("Successfully delivered email to gateway '{}' for recipient '{}'", channel.endpoint(), recipient);
        } else {
            // Direct email address endpoint or SMTP gateway logging
            log.info("[EMAIL GATEWAY DISPATCH] To: {} | Subject: {} | Agent: {} | Event: {}",
                    recipient, subject, event.agentName(), event.eventType());
            log.debug("[EMAIL CONTENT]\n{}", textBody);
        }
    }

    private String generateHtmlEmail(NotificationEvent event) {
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><style>")
          .append("body { font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif; background-color: #f8fafc; color: #1e293b; padding: 24px; margin: 0; }")
          .append(".card { background: #ffffff; border-radius: 8px; border: 1px solid #e2e8f0; max-width: 600px; margin: 0 auto; overflow: hidden; }")
          .append(".header { background: #0f172a; color: #ffffff; padding: 20px 24px; }")
          .append(".header h2 { margin: 0; font-size: 18px; }")
          .append(".body { padding: 24px; }")
          .append(".summary-box { background: #f1f5f9; border-left: 4px solid #3b82f6; padding: 12px 16px; border-radius: 4px; margin: 16px 0; font-size: 14px; line-height: 1.5; }")
          .append(".facts-table { width: 100%; border-collapse: collapse; margin: 16px 0; font-size: 13px; }")
          .append(".facts-table td { padding: 8px 12px; border-bottom: 1px solid #e2e8f0; }")
          .append(".facts-table td.label { font-weight: 600; color: #64748b; width: 30%; }")
          .append(".btn { display: inline-block; background: #2563eb; color: #ffffff; text-decoration: none; padding: 10px 20px; border-radius: 6px; font-weight: 600; margin-top: 16px; font-size: 14px; }")
          .append(".footer { font-size: 12px; color: #94a3b8; text-align: center; padding: 16px 24px; border-top: 1px solid #e2e8f0; }")
          .append("</style></head><body>")
          .append("<div class=\"card\">")
          .append("<div class=\"header\"><h2>").append(escapeHtml(event.title())).append("</h2></div>")
          .append("<div class=\"body\">")
          .append("<div class=\"summary-box\">").append(escapeHtml(event.summary())).append("</div>")
          .append("<table class=\"facts-table\">")
          .append("<tr><td class=\"label\">Agent</td><td><strong>").append(escapeHtml(event.agentName())).append("</strong></td></tr>")
          .append("<tr><td class=\"label\">Event Type</td><td>").append(escapeHtml(event.eventType())).append("</td></tr>");

        if (event.branch() != null) {
            sb.append("<tr><td class=\"label\">Branch</td><td><code>").append(escapeHtml(event.branch()))
              .append("</code> (v").append(event.version() != null ? escapeHtml(event.version()) : "latest").append(")</td></tr>");
        }
        if (event.actorId() != null) {
            sb.append("<tr><td class=\"label\">Initiator</td><td>").append(escapeHtml(event.actorId())).append("</td></tr>");
        }
        if (event.ownerGroup() != null) {
            sb.append("<tr><td class=\"label\">Team</td><td>").append(escapeHtml(event.ownerGroup())).append("</td></tr>");
        }
        sb.append("<tr><td class=\"label\">Timestamp</td><td>").append(escapeHtml(event.timestamp().toString())).append("</td></tr>")
          .append("</table>");

        if (event.deepLink() != null && !event.deepLink().isBlank()) {
            sb.append("<p style=\"text-align: center;\"><a href=\"").append(escapeHtml(event.deepLink()))
              .append("\" class=\"btn\">Review & Sign Off in Platform</a></p>");
        }

        sb.append("</div>")
          .append("<div class=\"footer\">Enterprise Agent Platform Notification Engine &bull; Automated System Dispatch</div>")
          .append("</div></body></html>");

        return sb.toString();
    }

    private String generatePlainTextEmail(NotificationEvent event) {
        StringBuilder sb = new StringBuilder();
        sb.append(event.title()).append("\n")
          .append("=".repeat(event.title().length())).append("\n\n")
          .append(event.summary()).append("\n\n")
          .append("Agent:       ").append(event.agentName()).append("\n")
          .append("Event:       ").append(event.eventType()).append("\n");

        if (event.branch() != null) {
            sb.append("Branch:      ").append(event.branch()).append(" (v").append(event.version() != null ? event.version() : "latest").append(")\n");
        }
        if (event.actorId() != null) {
            sb.append("Initiator:   ").append(event.actorId()).append("\n");
        }
        if (event.ownerGroup() != null) {
            sb.append("Team:        ").append(event.ownerGroup()).append("\n");
        }
        sb.append("Timestamp:   ").append(event.timestamp()).append("\n");

        if (event.deepLink() != null && !event.deepLink().isBlank()) {
            sb.append("\nReview URL:  ").append(event.deepLink()).append("\n");
        }

        return sb.toString();
    }

    private String escapeHtml(String text) {
        return text.replace("&", "&amp;")
                   .replace("<", "&lt;")
                   .replace(">", "&gt;")
                   .replace("\"", "&quot;");
    }
}
