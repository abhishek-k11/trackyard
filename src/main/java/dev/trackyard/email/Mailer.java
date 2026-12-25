package dev.trackyard.email;

import java.util.List;
import java.util.Properties;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;

/** Sends plain text emails. */
@Component
public class Mailer {

    private final EmailProperties settings;
    private final JavaMailSenderImpl sender = new JavaMailSenderImpl();

    public Mailer(EmailProperties settings) {
        this.settings = settings;
        sender.setHost(settings.host());
        sender.setPort(settings.port());
        sender.setDefaultEncoding("UTF-8");
        Properties options = sender.getJavaMailProperties();
        // Without limits, a server that doesn't answer would block a worker for minutes
        for (String limit : List.of("connectiontimeout", "timeout", "writetimeout")) {
            options.setProperty("mail.smtp." + limit, "15000");
        }
        if (settings.port() == 465) {
            options.setProperty("mail.smtp.ssl.enable", "true");
        } else {
            options.setProperty("mail.smtp.starttls.enable", "true");
        }
        if (!settings.user().isBlank()) {
            sender.setUsername(settings.user());
            sender.setPassword(settings.password());
            options.setProperty("mail.smtp.auth", "true");
            // Never send the password without encryption
            options.setProperty("mail.smtp.starttls.required", String.valueOf(settings.port() != 465));
        }
    }

    public boolean isReady() {
        return !settings.host().isBlank();
    }

    /** @throws org.springframework.mail.MailException if the server doesn't take it */
    public void send(List<String> to, String subject, String text) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(settings.from().isBlank() ? settings.user() : settings.from());
        message.setTo(to.toArray(String[]::new));
        message.setSubject(subject);
        message.setText(text);
        sender.send(message);
    }
}
