
package pt.uportalegre.estgd.ei.es.notificationservice.service;

import jakarta.mail.*;
import jakarta.mail.search.ComparisonTerm;
import jakarta.mail.search.ReceivedDateTerm;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class BounceReader {

    private static final Pattern PERMANENT = Pattern.compile(
            "\\b5\\.\\d{1,3}\\.\\d{1,3}\\b|\\b5\\d{2}\\b");

    private static final Pattern TEMPORARY = Pattern.compile(
            "\\b4\\.\\d{1,3}\\.\\d{1,3}\\b|\\b4\\d{2}\\b");

    private static final Pattern MESSAGE_ID = Pattern.compile(
            "<[^<>\\s]+>");

    private final String username;
    private final String password;
    private final String host;
    private final int port;
    private final int lookbackDays;

    // Data extracted from a Gmail delivery failure report.
    public record BounceReport(
            String bounceMessageId,
            String references,
            String inReplyTo,
            String failedRecipient,
            String reason,
            boolean permanent
    ) {}

    public BounceReader(
            @Value("${spring.mail.username}") String username,
            @Value("${spring.mail.password}") String password,
            @Value("${spring.mail.imap.host:imap.gmail.com}") String host,
            @Value("${spring.mail.imap.port:993}") int port,
            @Value("${notifications.bounce.lookback-days:7}")
            int lookbackDays) {

        this.username = username;
        this.password = password;
        this.host = host;
        this.port = port;
        this.lookbackDays = lookbackDays;
    }

    public List<BounceReport> readBounces()
            throws MessagingException {

        Properties properties = new Properties();

        properties.put("mail.store.protocol", "imaps");
        properties.put("mail.imaps.host", host);
        properties.put("mail.imaps.port", String.valueOf(port));
        properties.put("mail.imaps.ssl.enable", "true");
        properties.put("mail.imaps.ssl.checkserveridentity", "true");
        properties.put("mail.imaps.connectiontimeout", "5000");
        properties.put("mail.imaps.timeout", "10000");
        properties.put("mail.imaps.writetimeout", "10000");

        Session session = Session.getInstance(properties);

        Store store = null;
        Folder inbox = null;

        try {
            store = session.getStore("imaps");
            store.connect(host, username, password);

            inbox = store.getFolder("INBOX");
            inbox.open(Folder.READ_ONLY);

            Calendar calendar = Calendar.getInstance();
            calendar.add(Calendar.DAY_OF_MONTH, -lookbackDays);

            Message[] messages = inbox.search(
                    new ReceivedDateTerm(
                            ComparisonTerm.GE,
                            calendar.getTime()
                    )
            );

            List<BounceReport> reports = new ArrayList<>();

            for (Message message : messages) {
                try {
                    parseBounce(message).ifPresent(reports::add);

                } catch (Exception exception) {
                    throw new MessagingException(
                            "Failed to parse IMAP message",
                            exception
                    );
                }
            }

            return reports;

        } finally {
            if (inbox != null && inbox.isOpen()) {
                inbox.close(false);
            }

            if (store != null && store.isConnected()) {
                store.close();
            }
        }
    }

    private Optional<BounceReport> parseBounce(Message message)
            throws Exception {

        String from = message.getFrom() == null
                ? ""
                : Arrays.toString(message.getFrom())
                .toLowerCase(Locale.ROOT);

        boolean isBounce =
                message.isMimeType("multipart/report")
                        || from.contains("mailer-daemon")
                        || from.contains("postmaster");

        if (!isBounce) {
            return Optional.empty();
        }

        String references = getHeader(message, "References");
        String inReplyTo = getHeader(message, "In-Reply-To");

        if (references.isBlank() && inReplyTo.isBlank()) {
            return Optional.empty();
        }

        String content = extractContent(message);

        boolean permanent = PERMANENT.matcher(content).find();
        boolean temporary = TEMPORARY.matcher(content).find();

        // Ignore reports without a recognized failure.
        if (!permanent && !temporary) {
            return Optional.empty();
        }

        String recipient =
                getHeader(message, "X-Failed-Recipients");

        if (recipient.isBlank()) {
            recipient = extractField(
                    content, "Final-Recipient");

            int separator = recipient.indexOf(';');

            if (separator >= 0) {
                recipient = recipient
                        .substring(separator + 1)
                        .trim();
            }
        }

        String reason = extractField(
                content, "Diagnostic-Code");

        if (reason.isBlank()) {
            reason = extractDiagnostic(content);
        }

        return Optional.of(new BounceReport(
                getHeader(message, "Message-ID"),
                references,
                inReplyTo,
                recipient,
                reason,
                permanent
        ));
    }

    private String extractContent(Part part)
            throws Exception {

        // Preserve structured delivery-status fields.
        if (part.isMimeType("message/delivery-status")
                || part.isMimeType("text/rfc822-headers")) {

            try (var stream = part.getInputStream()) {
                return new String(
                        stream.readNBytes(65536),
                        StandardCharsets.ISO_8859_1
                );
            }
        }

        Object content = part.getContent();

        if (content instanceof String text) {
            return text;
        }

        if (content instanceof Multipart multipart) {
            StringBuilder result = new StringBuilder();

            for (int i = 0; i < multipart.getCount(); i++) {
                result.append(
                        extractContent(multipart.getBodyPart(i))
                ).append('\n');
            }

            return result.toString();
        }

        if (content instanceof Message nested) {
            return extractContent(nested);
        }

        return "";
    }

    private String extractField(String text, String field) {

        Matcher matcher = Pattern.compile(
                "(?im)^" + Pattern.quote(field)
                        + ":\\s*(.+)$"
        ).matcher(text);

        return matcher.find()
                ? matcher.group(1).trim()
                : "";
    }

    private String extractDiagnostic(String text) {

        Matcher matcher = Pattern.compile(
                "(?im)^.*(?:[45]\\d\\d\\s+[45]\\.\\d+\\.\\d+).*$"
        ).matcher(text);

        return matcher.find()
                ? matcher.group().trim()
                : "Delivery failure reported by mail server";
    }

    private String getHeader(Message message, String name)
            throws MessagingException {

        String[] values = message.getHeader(name);

        return values == null
                ? ""
                : String.join(" ", values);
    }

    public static List<String> extractMessageIds(String header) {

        if (header == null || header.isBlank()) {
            return List.of();
        }

        List<String> ids = new ArrayList<>();
        Matcher matcher = MESSAGE_ID.matcher(header);

        while (matcher.find()) {
            ids.add(matcher.group());
        }

        return ids;
    }
}
