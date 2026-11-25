package com.agentplatform.notification;

/**
 * Pluggable SPI for Enterprise Notification Implementors.
 * Decouples notification dispatching from concrete messaging platforms
 * (Slack, Microsoft Teams, Email, Generic Webhooks, PagerDuty, etc.).
 *
 * <p>Enterprises can plug in custom implementors (e.g. Discord, OpsGenie, Telegram,
 * Internal SMS/Message Bus) by implementing this interface and registering as a Spring bean.
 */
public interface NotificationChannelProvider {

    /**
     * Returns the channel type supported by this provider.
     */
    NotificationChannelDef.ChannelType channelType();

    /**
     * Dispatches the notification event to the configured channel.
     *
     * @param channel The notification channel definition (endpoint, headers, etc.)
     * @param event The notification event to deliver
     * @throws Exception if delivery fails
     */
    void dispatch(NotificationChannelDef channel, NotificationEvent event) throws Exception;
}
