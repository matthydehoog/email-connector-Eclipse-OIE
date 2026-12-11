/*
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
 * If a copy of the MPL was not distributed with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 */

package com.mirth.connect.connectors.email.server;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.BodyPart;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Header;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.internet.ContentType;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MailDateFormat;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.internet.MimePart;
import jakarta.mail.internet.MimePartDataSource;
import jakarta.mail.internet.MimeUtility;
import jakarta.mail.search.FlagTerm;

import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPStore;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.mirth.connect.connectors.email.shared.EmailReceiverProperties;

/**
 * Connects to one POP3 or IMAP mailbox, reads whatever is waiting, hands each
 * message to a callback as a simple XML string and afterwards applies the
 * after processing action (none, delete or, for IMAP, mark as read or move to a
 * folder), or the error action for a mail that could not be dispatched. No
 * dependency on the engine; EmailReceiver wires it into the channel.
 */
public class EmailPoller {

    private static final Logger logger = LogManager.getLogger(EmailPoller.class);
    private final boolean imap;
    private final String host;
    private final int port;
    private final boolean useSsl;
    private final String username;
    private final String password;
    private final String folderName;
    private final boolean unreadOnly;
    private final String afterProcessingAction;
    private final String moveToFolderName;
    private final String errorAction;
    private final String errorMoveToFolderName;
    private final boolean includeHeaders;
    private final boolean includeHtmlBody;
    private final boolean includeAttachments;
    private final String maxAttachmentSize;
    private final long maxAttachmentBytes;
    /** For the tests: copy and delete even when the server supports MOVE. */
    boolean useMoveCommand = true;

    public EmailPoller(EmailReceiverProperties properties, int port) {
        this.imap = properties.isImap();
        this.host = properties.getHost().trim();
        this.port = port;
        this.useSsl = properties.isUseSsl();
        this.username = properties.getUsername();
        this.password = properties.getPassword();
        this.folderName = properties.getFolder().trim();
        this.unreadOnly = properties.isUnreadOnly();
        // The getters only return actions the protocol supports (POP3: NONE or DELETE).
        this.afterProcessingAction = properties.getAfterProcessingAction();
        this.moveToFolderName = properties.getMoveToFolder().trim();
        this.errorAction = properties.getErrorAction();
        this.errorMoveToFolderName = properties.getErrorMoveToFolder().trim();
        this.includeHeaders = properties.isIncludeHeaders();
        this.includeHtmlBody = properties.isIncludeHtmlBody();
        this.includeAttachments = properties.isIncludeAttachments();
        this.maxAttachmentSize = properties.getMaxAttachmentSize().trim();
        this.maxAttachmentBytes = properties.getMaxAttachmentBytes();
    }

    /** What became of one mail handed to the {@link MessageHandler}. */
    public enum Result {
        /** The channel accepted the mail: apply the after processing action. */
        DISPATCHED,
        /** The mail could not be dispatched: apply the error action. */
        FAILED,
        /** Not dispatched for a reason that is not the mail's fault (the channel is stopping): leave it. */
        SKIPPED
    }

    public interface MessageHandler {
        /**
         * @param rawXml the fetched message serialized as XML
         * @param sourceMap mail details for the channel's source map (see {@link EmailPoller#sourceMap})
         * @return what became of the mail; an exception counts as {@link Result#FAILED}
         */
        Result handle(String rawXml, Map<String, Object> sourceMap);
    }

    /**
     * Connects, processes every message currently in the mailbox (POP3: the
     * INBOX; IMAP: the configured folder, optionally only unread mail), then
     * disconnects. Safe to call repeatedly from a scheduled task - it
     * does not keep a connection open between polls.
     */
    public void poll(MessageHandler handler) throws MessagingException {
        String label = label();
        String protocol = protocol();
        boolean move = EmailReceiverProperties.ACTION_MOVE.equals(afterProcessingAction);
        boolean errorMove = EmailReceiverProperties.ACTION_MOVE.equals(errorAction);
        // Every action but NONE changes the mailbox.
        boolean writable = !EmailReceiverProperties.ACTION_NONE.equals(afterProcessingAction)
                || !EmailReceiverProperties.ACTION_NONE.equals(errorAction);
        if (includeAttachments && maxAttachmentBytes < 0) {
            throw new MessagingException("Max attachment size \"" + maxAttachmentSize
                    + "\" is not a whole number of KB; enter 0 for no limit");
        }

        Session session = Session.getInstance(mailProperties(protocol));
        Store store = null;
        Folder folder = null;
        // Set when a mail was flagged as deleted (deleted, or copied for a move), so closing the folder must expunge.
        boolean expunge = false;

        try {
            store = session.getStore(protocol);
            store.connect(host, port, username, password);

            folder = store.getFolder(imap ? folderName : "INBOX");
            folder.open(writable ? Folder.READ_WRITE : Folder.READ_ONLY);

            Folder moveToFolder = move ? targetFolder(store, folder, moveToFolderName, "Move-to folder") : null;
            Folder errorMoveToFolder = errorMove ? targetFolder(store, folder, errorMoveToFolderName, "Error move-to folder") : null;
            boolean serverMoves = useMoveCommand && store instanceof IMAPStore && ((IMAPStore) store).hasCapability("MOVE");

            Message[] messages = imap && unreadOnly
                    ? folder.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false))
                    : folder.getMessages();
            logger.info("{} poll of {}@{}{}: {} message(s) found", label, username, host,
                    imap ? "/" + folderName : "", messages.length);

            for (Message message : messages) {
                Result result;
                try {
                    ZoneId zone = ZoneId.systemDefault();
                    String xml = toXml(message, zone, includeHeaders, includeHtmlBody, includeAttachments, maxAttachmentBytes);
                    result = handler.handle(xml, sourceMap(message, username + "@" + host, imap ? folderName : null, zone));
                } catch (Exception e) {
                    logger.error("Failed to process one {} message", label, e);
                    result = Result.FAILED;
                }

                try {
                    if (result == Result.DISPATCHED) {
                        if (move) {
                            // So the mail arrives in the move-to folder as read.
                            message.setFlag(Flags.Flag.SEEN, true);
                        }
                        expunge |= apply(afterProcessingAction, folder, message, moveToFolder, serverMoves);
                    } else if (result == Result.FAILED) {
                        logger.warn("A {} message could not be dispatched; error action {}", label, errorAction);
                        expunge |= apply(errorAction, folder, message, errorMoveToFolder, serverMoves);
                    }
                } catch (Exception e) {
                    logger.error("Failed to delete, mark or move one {} message; leaving it where it is", label, e);
                }
            }
        } finally {
            closeQuietly(folder, expunge);
            closeQuietly(store);
        }
    }

    /**
     * Test Connection with the settings of the panel: checks the host and port, then
     * {@link #testConnection()}.
     *
     * @return a message for the user
     * @throws MessagingException with a message for the user
     */
    public static String testConnection(EmailReceiverProperties properties) throws MessagingException {
        String host = properties.getHost() == null ? "" : properties.getHost().trim();
        if (host.isEmpty()) {
            throw new MessagingException("Enter the host name of the mail server");
        }
        String portText = properties.getPort() == null ? "" : properties.getPort().trim();
        int port;
        try {
            port = Integer.parseInt(portText);
        } catch (NumberFormatException e) {
            port = 0;
        }
        if (port < 1 || port > 65535) {
            throw new MessagingException("Invalid port \"" + portText + "\"; enter a number from 1 to 65535");
        }
        return new EmailPoller(properties, port).testConnection();
    }

    /**
     * For the Test Connection button: connects, logs in and opens the folder that is read (POP3: the
     * INBOX), read-only, and says how many mails are waiting. Changes nothing on the server: the IMAP
     * move-to folders are only looked up, not created.
     *
     * @return a message for the user
     * @throws MessagingException with a message for the user when the host, the login or the folder fails
     */
    public String testConnection() throws MessagingException {
        String label = label();
        String protocol = protocol();
        String server = host + ":" + port;
        String folderToRead = imap ? folderName : "INBOX";

        Session session = Session.getInstance(mailProperties(protocol));
        Store store = null;
        Folder folder = null;
        try {
            store = session.getStore(protocol);
            try {
                store.connect(host, port, username, password);
            } catch (AuthenticationFailedException e) {
                throw new MessagingException("Connected to the " + label + " server " + server + ", but the login as "
                        + username + " failed: " + reason(e), e);
            } catch (MessagingException e) {
                throw new MessagingException("Could not connect to the " + label + " server " + server
                        + (useSsl ? " with SSL" : " without SSL") + ": " + reason(e), e);
            }

            folder = store.getFolder(folderToRead);
            if (imap && !folder.exists()) {
                throw new MessagingException("Logged in to the IMAP server " + server + " as " + username
                        + ", but the folder \"" + folderToRead + "\" does not exist");
            }
            folder.open(Folder.READ_ONLY);

            StringBuilder result = new StringBuilder("Connected to the " + label + " server " + server
                    + (useSsl ? " with SSL" : "") + " and logged in as " + username + ".");
            int count = folder.getMessageCount();
            if (imap) {
                result.append(" Folder \"").append(folderToRead).append("\": ").append(mails(count))
                        .append(", ").append(folder.getUnreadMessageCount()).append(" unread.");
                if (EmailReceiverProperties.ACTION_MOVE.equals(afterProcessingAction)) {
                    result.append(missingFolderNote(store, moveToFolderName, "Move-to folder"));
                }
                if (EmailReceiverProperties.ACTION_MOVE.equals(errorAction)) {
                    result.append(missingFolderNote(store, errorMoveToFolderName, "Error move-to folder"));
                }
            } else {
                result.append(" The mailbox has ").append(mails(count)).append(".");
            }
            return result.toString();
        } finally {
            closeQuietly(folder, false);
            closeQuietly(store);
        }
    }

    private static String mails(int count) {
        return count + (count == 1 ? " mail" : " mails");
    }

    private static String missingFolderNote(Store store, String name, String setting) throws MessagingException {
        if (name.isEmpty() || store.getFolder(name).exists()) {
            return "";
        }
        return " " + setting + " \"" + name + "\" does not exist yet; it is created on the first poll.";
    }

    /** The message of an exception and of its causes, e.g. "Couldn't connect to host ...: imap.example.org". */
    static String reason(Throwable t) {
        StringBuilder reason = new StringBuilder();
        for (Throwable cause = t; cause != null && reason.length() < 500; cause = cause.getCause()) {
            String message = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage().trim();
            if (cause instanceof UnknownHostException) {
                // Its message is only the host name.
                message = "unknown host " + message;
            }
            if (message.isEmpty() || reason.indexOf(message) >= 0) {
                continue;
            }
            if (reason.length() > 0) {
                reason.append(": ");
            }
            reason.append(message);
        }
        return reason.length() == 0 ? t.getClass().getSimpleName() : reason.toString();
    }

    private String protocol() {
        return (imap ? "imap" : "pop3") + (useSsl ? "s" : "");
    }

    /** JavaMail settings for {@code protocol} (pop3, pop3s, imap or imaps), with 15 second timeouts. */
    private Properties mailProperties(String protocol) {
        Properties mailProps = new Properties();
        mailProps.setProperty("mail.store.protocol", protocol);
        mailProps.setProperty("mail." + protocol + ".host", host);
        mailProps.setProperty("mail." + protocol + ".port", String.valueOf(port));
        mailProps.setProperty("mail." + protocol + ".connectiontimeout", "15000");
        mailProps.setProperty("mail." + protocol + ".timeout", "15000");
        if (imap) {
            // Reading a mail must not mark it as read: only a successfully dispatched mail may be.
            mailProps.setProperty("mail." + protocol + ".peek", "true");
        }
        return mailProps;
    }

    /**
     * Applies an after processing or error action to one mail.
     *
     * @return true when the mail was flagged as deleted, so the folder must be expunged on close
     */
    private static boolean apply(String action, Folder source, Message message, Folder target, boolean serverMoves)
            throws MessagingException {
        switch (action) {
            case EmailReceiverProperties.ACTION_DELETE:
                message.setFlag(Flags.Flag.DELETED, true);
                return true;
            case EmailReceiverProperties.ACTION_MARK_AS_READ:
                message.setFlag(Flags.Flag.SEEN, true);
                return false;
            case EmailReceiverProperties.ACTION_MOVE:
                return move(source, message, target, serverMoves);
            default:
                return false;
        }
    }

    /**
     * The IMAP folder handled or failed mail is moved to, created when it does not exist yet.
     * Fails the poll with a clear message when it is the folder being read or cannot be created.
     */
    private Folder targetFolder(Store store, Folder source, String name, String setting) throws MessagingException {
        if (name.isEmpty()) {
            throw new MessagingException(setting + " is empty; enter the IMAP folder to move mail to");
        }
        Folder target = store.getFolder(name);
        if (target.getFullName().equals(source.getFullName())) {
            throw new MessagingException(setting + " \"" + name + "\" is the folder being read; choose another folder");
        }
        if (!target.exists()) {
            logger.info("IMAP folder {} does not exist on {}; creating it", name, host);
            boolean created;
            try {
                created = target.create(Folder.HOLDS_MESSAGES);
            } catch (MessagingException e) {
                throw new MessagingException(setting + " \"" + name + "\" does not exist and could not be created on " + host
                        + ": " + e.getMessage(), e);
            }
            if (!created) {
                throw new MessagingException(setting + " \"" + name + "\" does not exist and could not be created on " + host);
            }
            try {
                // So mail clients that only show subscribed folders show it too.
                target.setSubscribed(true);
            } catch (MessagingException e) {
                logger.debug("Could not subscribe to IMAP folder {}", name, e);
            }
        }
        return target;
    }

    /**
     * Moves one mail to another folder: with the IMAP MOVE command when the server has it,
     * otherwise by copying it and flagging the original as deleted.
     *
     * @return true when the original was only flagged, so the folder must be expunged on close
     */
    private static boolean move(Folder source, Message message, Folder target, boolean serverMoves) throws MessagingException {
        if (serverMoves) {
            ((IMAPFolder) source).moveMessages(new Message[] {message}, target);
            return false;
        }
        source.copyMessages(new Message[] {message}, target);
        message.setFlag(Flags.Flag.DELETED, true);
        return true;
    }

    /** {@link #toXml(Message, ZoneId, boolean)} in the server's time zone, without the headers. */
    static String toXml(Message message) throws MessagingException, IOException {
        return toXml(message, ZoneId.systemDefault(), false);
    }

    /** {@link #toXml(Message, ZoneId, boolean, boolean, boolean, long)} without the HTML body and the attachments. */
    static String toXml(Message message, ZoneId zone, boolean includeHeaders) throws MessagingException, IOException {
        return toXml(message, zone, includeHeaders, false, false, 0);
    }

    /** {@link #toXml(Message, ZoneId, boolean, boolean, boolean, long)} without the HTML body. */
    static String toXml(Message message, ZoneId zone, boolean includeHeaders, boolean includeAttachments,
            long maxAttachmentBytes) throws MessagingException, IOException {
        return toXml(message, zone, includeHeaders, false, includeAttachments, maxAttachmentBytes);
    }

    /**
     * Serializes a JavaMail Message into a small, self-contained XML
     * document. This is deliberately simple - keep transformation logic
     * (parsing this XML, extracting attachments, etc.) in the channel's
     * source transformer where it belongs, not in the plugin. Package-private for the tests.
     *
     * <p>{@code sentDate} keeps Java's {@link Date#toString()} format of the first versions, so existing
     * transformers keep working (empty, not "null", when the mail has no Date header); {@code receivedDate} uses the same format. {@code sentDateIso} and
     * {@code receivedDateIso} are ISO 8601 in {@code zone}. A value the mail does not have is an empty element.
     *
     * @param includeHeaders also add a {@code headers} element with every header of the mail, in order
     * @param includeHtmlBody also add an {@code htmlBody} element with the original HTML of the mail (see
     *        {@link #extractHtml(Part)}), after the plain-text {@code body}; empty when the mail has no HTML
     * @param includeAttachments also add an {@code attachments} element with every attachment, base64 encoded
     * @param maxAttachmentBytes the largest attachment whose content is added; 0 for no limit
     */
    static String toXml(Message message, ZoneId zone, boolean includeHeaders, boolean includeHtmlBody,
            boolean includeAttachments, long maxAttachmentBytes) throws MessagingException, IOException {
        Date sent = message.getSentDate();
        Date received = receivedDate(message);
        StringBuilder xml = new StringBuilder();
        xml.append("<email>\n");
        xml.append("  <subject>").append(escape(message.getSubject())).append("</subject>\n");
        xml.append("  <from>").append(escape(addressesToString(message.getFrom()))).append("</from>\n");
        xml.append("  <to>").append(escape(addressesToString(message.getRecipients(Message.RecipientType.TO)))).append("</to>\n");
        xml.append("  <cc>").append(escape(addressesToString(message.getRecipients(Message.RecipientType.CC)))).append("</cc>\n");
        xml.append("  <replyTo>").append(escape(replyTo(message))).append("</replyTo>\n");
        xml.append("  <messageId>").append(escape(messageId(message))).append("</messageId>\n");
        xml.append("  <sentDate>").append(sent == null ? "" : sent.toString()).append("</sentDate>\n");
        xml.append("  <sentDateIso>").append(iso(sent, zone)).append("</sentDateIso>\n");
        xml.append("  <receivedDate>").append(received == null ? "" : received.toString()).append("</receivedDate>\n");
        xml.append("  <receivedDateIso>").append(iso(received, zone)).append("</receivedDateIso>\n");
        if (includeHeaders) {
            appendHeaders(xml, message);
        }
        String body = cleanText(extractText(message)).replace("]]>", "]]]]><![CDATA[>");
        xml.append("  <body><![CDATA[").append(body).append("]]></body>\n");
        if (includeHtmlBody) {
            String html = extractHtml(message);
            html = html == null ? "" : removeInvalidXmlChars(html).replace("]]>", "]]]]><![CDATA[>");
            xml.append("  <htmlBody><![CDATA[").append(html).append("]]></htmlBody>\n");
        }
        if (includeAttachments) {
            appendAttachments(xml, message, maxAttachmentBytes);
        }
        xml.append("</email>\n");
        return xml.toString();
    }

    /** {@code <headers><header name="...">value</header>...</headers>}: every header, unfolded and decoded. */
    private static void appendHeaders(StringBuilder xml, Message message) throws MessagingException {
        xml.append("  <headers>\n");
        Enumeration<Header> headers = message.getAllHeaders();
        while (headers.hasMoreElements()) {
            Header header = headers.nextElement();
            xml.append("    <header name=\"").append(escape(header.getName()).replace("\"", "&quot;")).append("\">")
                    .append(escape(decodeHeader(header.getValue()))).append("</header>\n");
        }
        xml.append("  </headers>\n");
    }

    /**
     * {@code <attachments><attachment filename="..." contentType="..." size="...">base64</attachment>...</attachments>}:
     * every attachment of the mail (see {@link #isAttachment(Part)}), in order. {@code size} is the decoded size in
     * bytes. An attachment larger than {@code maxAttachmentBytes} (0: no limit) has no content and
     * {@code omitted="tooLarge"}. Without attachments the element is empty.
     */
    private static void appendAttachments(StringBuilder xml, Message message, long maxAttachmentBytes)
            throws MessagingException, IOException {
        List<Part> attachments = new ArrayList<>();
        collectAttachments(message, attachments);
        if (attachments.isEmpty()) {
            xml.append("  <attachments/>\n");
            return;
        }
        xml.append("  <attachments>\n");
        for (Part attachment : attachments) {
            ByteArrayOutputStream content = new ByteArrayOutputStream();
            long size = readUpTo(attachment, content, maxAttachmentBytes);
            boolean tooLarge = maxAttachmentBytes > 0 && size > maxAttachmentBytes;
            xml.append("    <attachment filename=\"").append(attribute(fileName(attachment)))
                    .append("\" contentType=\"").append(attribute(baseType(attachment)))
                    .append("\" size=\"").append(size).append('"');
            if (tooLarge) {
                logger.warn("Attachment {} ({} bytes) is larger than the max attachment size of {} bytes; its content is left out",
                        fileName(attachment), size, maxAttachmentBytes);
                xml.append(" omitted=\"tooLarge\"/>\n");
            } else {
                xml.append('>').append(Base64.getEncoder().encodeToString(content.toByteArray())).append("</attachment>\n");
            }
        }
        xml.append("  </attachments>\n");
    }

    /** The attachments of a part and of the multiparts in it, in order. An attached mail is one attachment. */
    private static void collectAttachments(Part part, List<Part> attachments) throws MessagingException {
        if (isAttachment(part)) {
            attachments.add(part);
        } else if (part.isMimeType("multipart/*")) {
            Multipart multipart = openMultipart(part);
            for (int i = 0; i < multipart.getCount(); i++) {
                collectAttachments(multipart.getBodyPart(i), attachments);
            }
        }
    }

    /**
     * Copies the decoded content of a part to {@code out}, but stops copying (not counting) once it is larger
     * than {@code max} bytes (0: no limit).
     *
     * @return the decoded size in bytes
     */
    private static long readUpTo(Part part, ByteArrayOutputStream out, long max) throws MessagingException, IOException {
        long size = 0;
        byte[] buffer = new byte[8192];
        // Through the DataSource, like openMultipart: an attached mail (message/rfc822) comes as its raw text.
        try (InputStream in = new MimePartDataSource((MimePart) part).getInputStream()) {
            int n;
            while ((n = in.read(buffer)) > 0) {
                if (max <= 0 || size + n <= max) {
                    out.write(buffer, 0, n);
                } else if (size <= max) {
                    out.reset();
                }
                size += n;
            }
        }
        return size;
    }

    /** The file name of an attachment, decoded; empty when it has none. */
    private static String fileName(Part part) throws MessagingException {
        String name;
        try {
            name = part.getFileName();
        } catch (MessagingException e) {
            name = null;
        }
        return removeInvalidXmlChars(decodeHeader(name));
    }

    /** The content type without parameters, in lower case, e.g. application/pdf. */
    private static String baseType(Part part) throws MessagingException {
        String type = part.getContentType();
        if (type == null) {
            return "application/octet-stream";
        }
        try {
            return new ContentType(type).getBaseType().toLowerCase(Locale.ROOT);
        } catch (jakarta.mail.internet.ParseException e) {
            int semicolon = type.indexOf(';');
            return (semicolon < 0 ? type : type.substring(0, semicolon)).trim().toLowerCase(Locale.ROOT);
        }
    }

    private static String attribute(String value) {
        return escape(value).replace("\"", "&quot;");
    }

    /** A header value on one line, with encoded words (=?UTF-8?Q?...?=) decoded. */
    private static String decodeHeader(String value) {
        if (value == null) {
            return "";
        }
        String unfolded = MimeUtility.unfold(value).trim();
        try {
            return MimeUtility.decodeText(unfolded);
        } catch (UnsupportedEncodingException | RuntimeException e) {
            return unfolded;
        }
    }

    /**
     * The mail details for the channel's source map, so filters and destinations can use
     * them without parsing the XML: subject, from, to, cc, replyTo, messageId, sentDate and
     * receivedDate (ISO 8601), mailbox (user@host) and, for IMAP, folder. A missing value is an empty string.
     */
    static Map<String, Object> sourceMap(Message message, String mailbox, String folder, ZoneId zone)
            throws MessagingException {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("subject", removeInvalidXmlChars(nullToEmpty(message.getSubject())));
        map.put("from", addressesToString(message.getFrom()));
        map.put("to", addressesToString(message.getRecipients(Message.RecipientType.TO)));
        map.put("cc", addressesToString(message.getRecipients(Message.RecipientType.CC)));
        map.put("replyTo", replyTo(message));
        map.put("messageId", messageId(message));
        map.put("sentDate", iso(message.getSentDate(), zone));
        map.put("receivedDate", iso(receivedDate(message), zone));
        map.put("mailbox", mailbox);
        if (folder != null) {
            map.put("folder", folder);
        }
        return map;
    }

    /** ISO 8601 with the offset of {@code zone}, e.g. 2026-09-17T08:12:00+02:00; empty for null. */
    private static String iso(Date date, ZoneId zone) {
        return date == null ? ""
                : OffsetDateTime.ofInstant(date.toInstant(), zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    /**
     * When the mail arrived: for IMAP the server's internal date. POP3 has none, so then the date of the
     * newest (top) Received header that has a readable date. Null when neither is there.
     */
    static Date receivedDate(Message message) throws MessagingException {
        Date received = message.getReceivedDate();
        if (received != null) {
            return received;
        }
        String[] headers = message.getHeader("Received");
        if (headers == null) {
            return null;
        }
        for (String header : headers) {
            int semicolon = header == null ? -1 : header.lastIndexOf(';');
            if (semicolon < 0) {
                continue;
            }
            try {
                Date date = new MailDateFormat().parse(MimeUtility.unfold(header.substring(semicolon + 1)).trim());
                if (date != null) {
                    return date;
                }
            } catch (ParseException | RuntimeException e) {
                // Try the next Received header.
            }
        }
        return null;
    }

    /** The Reply-To address(es); empty when the mail has no Reply-To header (getReplyTo() would give From). */
    private static String replyTo(Message message) throws MessagingException {
        String[] header = message.getHeader("Reply-To");
        if (header == null || header.length == 0) {
            return "";
        }
        try {
            return addressesToString(message.getReplyTo());
        } catch (MessagingException e) {
            // An address that cannot be parsed: the header as it is.
            return decodeHeader(header[0]);
        }
    }

    private static String messageId(Message message) throws MessagingException {
        if (message instanceof MimeMessage) {
            return nullToEmpty(((MimeMessage) message).getMessageID()).trim();
        }
        String[] header = message.getHeader("Message-ID");
        return header == null || header.length == 0 ? "" : nullToEmpty(header[0]).trim();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String addressesToString(jakarta.mail.Address[] addresses) {
        if (addresses == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (jakarta.mail.Address address : addresses) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(address instanceof InternetAddress
                    ? ((InternetAddress) address).getAddress()
                    : address.toString());
        }
        return sb.toString();
    }

    /**
     * Returns the plain-text body of a message. In a multipart/alternative
     * the text/plain version wins; HTML is only used (converted to plain
     * text) when no plain-text version exists. Attachments and non-text
     * parts are skipped.
     */
    private static String extractText(Part part) throws MessagingException, IOException {
        if (part.isMimeType("multipart/alternative")) {
            String plain = null;
            String fallback = "";
            Multipart multipart = openMultipart(part);
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart bodyPart = multipart.getBodyPart(i);
                if (isAttachment(bodyPart)) {
                    continue;
                }
                if (bodyPart.isMimeType("text/plain")) {
                    if (plain == null) {
                        plain = readText(bodyPart);
                    }
                } else {
                    String other = extractText(bodyPart);
                    if (!other.isBlank()) {
                        fallback = other;
                    }
                }
            }
            return plain != null && !plain.isBlank() ? plain : fallback;
        }
        if (part.isMimeType("multipart/*")) {
            StringBuilder text = new StringBuilder();
            Multipart multipart = openMultipart(part);
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart bodyPart = multipart.getBodyPart(i);
                if (isAttachment(bodyPart)) {
                    continue;
                }
                String piece = extractText(bodyPart);
                if (!piece.isBlank()) {
                    if (text.length() > 0) {
                        text.append('\n');
                    }
                    text.append(piece);
                }
            }
            return text.toString();
        }
        if (part.isMimeType("text/html")) {
            return htmlToText(readText(part));
        }
        if (part.isMimeType("text/*")) {
            return readText(part);
        }
        return "";
    }

    /**
     * Returns the original HTML of a message, or null when it has none. In a multipart/alternative the
     * last HTML version wins (the order goes from plainest to richest); in other multiparts (mixed,
     * related) the first part with HTML. Attachments, also HTML files, are skipped.
     */
    static String extractHtml(Part part) throws MessagingException, IOException {
        if (part.isMimeType("multipart/*")) {
            boolean alternative = part.isMimeType("multipart/alternative");
            String html = null;
            Multipart multipart = openMultipart(part);
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart bodyPart = multipart.getBodyPart(i);
                if (isAttachment(bodyPart)) {
                    continue;
                }
                String piece = extractHtml(bodyPart);
                if (piece != null && !piece.isBlank()) {
                    html = piece;
                    if (!alternative) {
                        break;
                    }
                }
            }
            return html;
        }
        if (part.isMimeType("text/html")) {
            return readText(part);
        }
        return null;
    }

    private static Multipart openMultipart(Part part) throws MessagingException {
        // Parse via a DataSource instead of getContent(): the engine ships an older
        // com.sun.mail / javax.activation on the shared classpath, and its mailcap
        // handlers clash with the jakarta.activation this plugin bundles.
        return new MimeMultipart(new MimePartDataSource((MimePart) part));
    }

    /**
     * A part marked as attachment ({@code Content-Disposition: attachment}), or a file without any
     * Content-Disposition that is not shown in the body: a part with a file name that is not text, not a
     * multipart and has no Content-ID (an image an HTML body refers to). Inline parts are not attachments.
     */
    static boolean isAttachment(Part part) throws MessagingException {
        String disposition;
        try {
            disposition = part.getDisposition();
        } catch (MessagingException e) {
            disposition = null;
        }
        if (disposition != null) {
            return Part.ATTACHMENT.equalsIgnoreCase(disposition);
        }
        if (part.isMimeType("text/*") || part.isMimeType("multipart/*")) {
            return false;
        }
        String[] contentId = part.getHeader("Content-ID");
        if (contentId != null && contentId.length > 0) {
            return false;
        }
        String name;
        try {
            name = part.getFileName();
        } catch (MessagingException e) {
            name = null;
        }
        return name != null && !name.trim().isEmpty();
    }

    private static String readText(Part part) throws MessagingException, IOException {
        try (InputStream in = part.getInputStream();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            in.transferTo(out);
            return out.toString(charsetOf(part));
        }
    }

    /** Converts an HTML fragment/document to readable plain text (no external libraries). */
    static String htmlToText(String html) {
        String s = html;
        s = s.replaceAll("(?is)<(script|style|head)\\b.*?</\\1\\s*>", "");
        s = s.replaceAll("(?s)<!--.*?-->", "");
        s = s.replaceAll("(?i)<br\\s*/?>", "\n");
        s = s.replaceAll("(?i)<li\\b[^>]*>", "- ");
        s = s.replaceAll("(?i)</(p|div|tr|li|h[1-6]|table|ul|ol|blockquote)\\s*>", "\n");
        s = s.replaceAll("(?i)</t[dh]\\s*>", " ");
        s = s.replaceAll("(?s)<[^>]*>", "");
        return decodeEntities(s);
    }

    private static String decodeEntities(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);").matcher(s);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            String repl = null;
            if (name.startsWith("#")) {
                try {
                    int cp = name.startsWith("#x") || name.startsWith("#X")
                            ? Integer.parseInt(name.substring(2), 16)
                            : Integer.parseInt(name.substring(1));
                    repl = new String(Character.toChars(cp));
                } catch (IllegalArgumentException e) {
                    repl = null;
                }
            } else {
                switch (name) {
                    case "amp": repl = "&"; break;
                    case "lt": repl = "<"; break;
                    case "gt": repl = ">"; break;
                    case "quot": repl = "\""; break;
                    case "apos": repl = "'"; break;
                    case "nbsp": repl = " "; break;
                    case "ndash": repl = "–"; break;
                    case "mdash": repl = "—"; break;
                    case "hellip": repl = "…"; break;
                    case "euro": repl = "€"; break;
                    case "copy": repl = "©"; break;
                    default: repl = null;
                }
            }
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(repl != null ? repl : m.group()));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** Normalizes line endings, drops characters that are illegal in XML 1.0, trims and squeezes blank lines. */
    static String cleanText(String value) {
        if (value == null) {
            return "";
        }
        String s = value.replace("\r\n", "\n").replace('\r', '\n').replace(' ', ' ');
        s = removeInvalidXmlChars(s);
        s = s.replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n");
        return s.strip();
    }

    static String removeInvalidXmlChars(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        value.codePoints().forEach(cp -> {
            boolean ok = cp == 0x9 || cp == 0xA || cp == 0xD
                    || (cp >= 0x20 && cp <= 0xD7FF)
                    || (cp >= 0xE000 && cp <= 0xFFFD)
                    || (cp >= 0x10000 && cp <= 0x10FFFF);
            if (ok) {
                sb.appendCodePoint(cp);
            }
        });
        return sb.toString();
    }

    private static Charset charsetOf(Part part) {
        try {
            String contentType = part.getContentType();
            String charset = contentType == null ? null : new ContentType(contentType).getParameter("charset");
            if (charset != null) {
                return Charset.forName(MimeUtility.javaCharset(charset));
            }
        } catch (Exception e) {
            logger.debug("Unknown charset on message part, falling back to UTF-8", e);
        }
        return StandardCharsets.UTF_8;
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return removeInvalidXmlChars(value).replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    private void closeQuietly(Folder folder, boolean expunge) {
        if (folder != null && folder.isOpen()) {
            try {
                folder.close(expunge);
            } catch (MessagingException e) {
                logger.warn("Error closing {} folder", label(), e);
            }
        }
    }

    private void closeQuietly(Store store) {
        if (store != null && store.isConnected()) {
            try {
                store.close();
            } catch (MessagingException e) {
                logger.warn("Error closing {} store", label(), e);
            }
        }
    }

    /** POP3 or IMAP, for log messages. */
    private String label() {
        return imap ? "IMAP" : "POP3";
    }
}
