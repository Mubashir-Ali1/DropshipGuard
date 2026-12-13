package org.example.Service.notification;

import lombok.RequiredArgsConstructor;
import org.example.Util.StringUtils;
import org.example.entity.Client;
import org.example.entity.StockAlert;
import org.example.entity.Users;
import org.example.repository.ClientRepository;
import org.example.repository.StockAlertRepository;
import org.example.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Emails a stock alert to the account owner (the user who manages the client) once the change is committed.
 * Email is skipped (alert stays in-app only) unless spring.mail.host is set and app.alerts.email.enabled=true.
 */
@Component
@RequiredArgsConstructor
public class StockAlertNotifier {

    private static final Logger LOG = LoggerFactory.getLogger(StockAlertNotifier.class);

    private final StockAlertRepository alertRepository;
    private final ClientRepository clientRepository;
    private final UserRepository userRepository;
    private final ObjectProvider<JavaMailSender> mailSender;

    @Value("${app.alerts.email.enabled:false}")
    private boolean emailEnabled;

    @Value("${app.alerts.email.from:no-reply@dropshipguard.local}")
    private String fromAddress;

    @Async
    @TransactionalEventListener(fallbackExecution = true)
    public void onAlertCreated(StockAlertCreatedEvent event) {
        StockAlert alert = alertRepository.findById(event.alertId()).orElse(null);
        if (alert == null) {
            return;
        }
        LOG.info("Stock alert [{}] client={} item={}: {}", alert.getType(), alert.getClientId(), alert.getItemNumber(), alert.getMessage());

        JavaMailSender sender = mailSender.getIfAvailable();
        if (!emailEnabled || sender == null) {
            return;
        }
        String to = recipient(alert.getClientId());
        if (StringUtils.isNullOrEmpty(to)) {
            LOG.warn("No email address for the owner of client {}, alert {} not emailed", alert.getClientId(), alert.getId());
            return;
        }
        try {
            SimpleMailMessage mail = new SimpleMailMessage();
            mail.setFrom(fromAddress);
            mail.setTo(to);
            mail.setSubject("Stock alert: " + alert.getItemTitle() + " (" + alert.getType() + ")");
            mail.setText(alert.getMessage());
            sender.send(mail);
            alert.setEmailSent(true);
            alertRepository.save(alert);
        } catch (Exception ex) {
            LOG.error("Failed to email stock alert {}", alert.getId(), ex);
        }
    }

    private String recipient(String clientId) {
        Client client = clientRepository.findById(clientId).orElse(null);
        if (client == null || StringUtils.isNullOrEmpty(client.getUserId())) {
            return null;
        }
        return userRepository.findById(client.getUserId()).map(Users::getEmail).orElse(null);
    }
}
