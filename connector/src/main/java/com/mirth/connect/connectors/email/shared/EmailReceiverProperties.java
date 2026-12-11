/*
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
 * If a copy of the MPL was not distributed with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 */

package com.mirth.connect.connectors.email.shared;

import java.util.Map;

import org.apache.commons.lang3.builder.EqualsBuilder;

import com.mirth.connect.donkey.model.channel.ConnectorProperties;
import com.mirth.connect.donkey.model.channel.PollConnectorProperties;
import com.mirth.connect.donkey.model.channel.PollConnectorPropertiesInterface;
import com.mirth.connect.donkey.model.channel.SourceConnectorProperties;
import com.mirth.connect.donkey.model.channel.SourceConnectorPropertiesInterface;
import com.mirth.connect.donkey.util.DonkeyElement;

/**
 * Settings of the "Email Reader" source connector, which reads a POP3 or an IMAP
 * mailbox. Shared between the server, the Swing administrator and (as JSON) the
 * web administrator.
 *
 * The engine's XStream deserializer does not run this constructor, so a channel
 * saved before IMAP support existed has null/false for the newer fields. The
 * getters therefore fall back to the POP3 behaviour those channels always had.
 */
public class EmailReceiverProperties extends ConnectorProperties implements PollConnectorPropertiesInterface, SourceConnectorPropertiesInterface {
    public static final String NAME = "Email Reader";

    public static final String MAIL_POP3 = "POP3";
    public static final String MAIL_IMAP = "IMAP";
    public static final String DEFAULT_FOLDER = "INBOX";

    /** After processing / error actions. MARK_AS_READ and MOVE are IMAP only. */
    public static final String ACTION_NONE = "NONE";
    public static final String ACTION_MARK_AS_READ = "MARK_AS_READ";
    public static final String ACTION_MOVE = "MOVE";
    public static final String ACTION_DELETE = "DELETE";
    public static final String DEFAULT_MOVE_TO_FOLDER = "Processed";
    public static final String DEFAULT_ERROR_MOVE_TO_FOLDER = "Error";
    /** Default largest attachment, in KB, that is put in the message with Include attachments. */
    public static final String DEFAULT_MAX_ATTACHMENT_SIZE = "10240";

    private PollConnectorProperties pollConnectorProperties;
    private SourceConnectorProperties sourceConnectorProperties;

    private String mailProtocol;
    private String host;
    private String port;
    private boolean useSsl;
    private String username;
    private String password;
    // Before 3.2 the only after-processing settings; still written for a downgrade, read for older channels.
    private boolean deleteAfterFetch;
    // IMAP only
    private String folder;
    private boolean unreadOnly;
    private boolean markAsRead;
    // After processing (null in channels saved before 3.2: derived from deleteAfterFetch and markAsRead)
    private String afterProcessingAction;
    private String moveToFolder;
    private String errorAction;
    private String errorMoveToFolder;
    // Message content (false in channels saved before 3.2: no headers element, as before)
    private boolean includeHeaders;
    // HTML body (false in channels saved before 3.2: only the plain-text body, as before)
    private boolean includeHtmlBody;
    // Attachments (false/null in channels saved before 3.2: attachments skipped, as before)
    private boolean includeAttachments;
    private String maxAttachmentSize;

    public EmailReceiverProperties() {
        pollConnectorProperties = new PollConnectorProperties();
        // The engine default of 5 seconds is far too eager for a mailbox.
        pollConnectorProperties.setPollingFrequency(60000);
        sourceConnectorProperties = new SourceConnectorProperties();

        mailProtocol = MAIL_POP3;
        host = "";
        port = "995";
        useSsl = true;
        username = "";
        password = "";
        deleteAfterFetch = false;
        folder = DEFAULT_FOLDER;
        unreadOnly = true;
        markAsRead = true;
        afterProcessingAction = ACTION_MARK_AS_READ;
        moveToFolder = DEFAULT_MOVE_TO_FOLDER;
        errorAction = ACTION_NONE;
        errorMoveToFolder = DEFAULT_ERROR_MOVE_TO_FOLDER;
        includeHeaders = false;
        includeHtmlBody = false;
        includeAttachments = false;
        maxAttachmentSize = DEFAULT_MAX_ATTACHMENT_SIZE;
    }

    /** The default port of a mail protocol, with or without SSL. */
    public static String defaultPort(String mailProtocol, boolean useSsl) {
        if (MAIL_IMAP.equals(mailProtocol)) {
            return useSsl ? "993" : "143";
        }
        return useSsl ? "995" : "110";
    }

    /** True for 110, 143, 993 and 995: ports that may be swapped when the protocol or SSL changes. */
    public static boolean isDefaultPort(String port) {
        return "110".equals(port) || "143".equals(port) || "993".equals(port) || "995".equals(port);
    }

    /** "POP3" or "IMAP"; channels saved before IMAP existed are POP3. */
    public String getMailProtocol() {
        return MAIL_IMAP.equals(mailProtocol) ? MAIL_IMAP : MAIL_POP3;
    }

    public void setMailProtocol(String mailProtocol) {
        this.mailProtocol = mailProtocol;
    }

    public boolean isImap() {
        return MAIL_IMAP.equals(mailProtocol);
    }

    public String getFolder() {
        return folder == null || folder.trim().isEmpty() ? DEFAULT_FOLDER : folder;
    }

    public void setFolder(String folder) {
        this.folder = folder;
    }

    public boolean isUnreadOnly() {
        return unreadOnly;
    }

    public void setUnreadOnly(boolean unreadOnly) {
        this.unreadOnly = unreadOnly;
    }

    public boolean isMarkAsRead() {
        return markAsRead;
    }

    public void setMarkAsRead(boolean markAsRead) {
        this.markAsRead = markAsRead;
    }

    /**
     * What happens to a mail once the channel accepted it: NONE, MARK_AS_READ (IMAP), MOVE (IMAP, to
     * {@link #getMoveToFolder()}, marked as read) or DELETE. POP3 only knows NONE and DELETE. Channels saved
     * before this setting existed get it from Delete after fetch and Mark as read, so they behave as before.
     */
    public String getAfterProcessingAction() {
        String action = afterProcessingAction;
        if (action == null || action.isEmpty()) {
            action = deleteAfterFetch ? ACTION_DELETE : markAsRead ? ACTION_MARK_AS_READ : ACTION_NONE;
        }
        return forProtocol(action, true);
    }

    /** Also keeps the older Delete after fetch and Mark as read in step, so a downgrade behaves alike. */
    public void setAfterProcessingAction(String afterProcessingAction) {
        this.afterProcessingAction = afterProcessingAction;
        if (afterProcessingAction != null) {
            deleteAfterFetch = ACTION_DELETE.equals(afterProcessingAction);
            markAsRead = ACTION_MARK_AS_READ.equals(afterProcessingAction) || ACTION_MOVE.equals(afterProcessingAction);
        }
    }

    /**
     * IMAP only: the folder handled mail is moved to with the MOVE action. "Processed" for a channel saved
     * before this setting existed, and for one saved with a pre-release build of 3.2 in which moveToFolder was
     * a Yes/No setting (stored as "true" or "false").
     */
    public String getMoveToFolder() {
        if (moveToFolder == null || "true".equals(moveToFolder) || "false".equals(moveToFolder)) {
            return DEFAULT_MOVE_TO_FOLDER;
        }
        return moveToFolder;
    }

    public void setMoveToFolder(String moveToFolder) {
        this.moveToFolder = moveToFolder;
    }

    /**
     * What happens to a mail that could not be read or handed to the channel: NONE (left where it is and
     * tried again on the next poll), MOVE (IMAP, to {@link #getErrorMoveToFolder()}) or DELETE.
     */
    public String getErrorAction() {
        return forProtocol(errorAction == null || errorAction.isEmpty() ? ACTION_NONE : errorAction, false);
    }

    public void setErrorAction(String errorAction) {
        this.errorAction = errorAction;
    }

    /** IMAP only: the folder failed mail is moved to with the MOVE error action. */
    public String getErrorMoveToFolder() {
        return errorMoveToFolder == null ? DEFAULT_ERROR_MOVE_TO_FOLDER : errorMoveToFolder;
    }

    public void setErrorMoveToFolder(String errorMoveToFolder) {
        this.errorMoveToFolder = errorMoveToFolder;
    }

    /** Also put every header of the mail in a {@code <headers>} element of the message XML. */
    public boolean isIncludeHeaders() {
        return includeHeaders;
    }

    public void setIncludeHeaders(boolean includeHeaders) {
        this.includeHeaders = includeHeaders;
    }

    /**
     * HTML body: also put the original HTML of the mail in an {@code <htmlBody>} element, next to the
     * plain-text {@code <body>} ("Include as well"). Off ("Convert to text": only the plain-text body) by
     * default and for channels saved before this setting existed.
     */
    public boolean isIncludeHtmlBody() {
        return includeHtmlBody;
    }

    public void setIncludeHtmlBody(boolean includeHtmlBody) {
        this.includeHtmlBody = includeHtmlBody;
    }

    /**
     * Also put every attachment of the mail, base64 encoded, in an {@code <attachments>} element of the
     * message XML. Off (attachments skipped) by default and for channels saved before this setting existed.
     */
    public boolean isIncludeAttachments() {
        return includeAttachments;
    }

    public void setIncludeAttachments(boolean includeAttachments) {
        this.includeAttachments = includeAttachments;
    }

    /**
     * The largest attachment, in KB, whose content is put in the message; 0 or empty is no limit. A larger
     * attachment is listed without its content. {@value #DEFAULT_MAX_ATTACHMENT_SIZE} for channels saved
     * before this setting existed.
     */
    public String getMaxAttachmentSize() {
        return maxAttachmentSize == null ? DEFAULT_MAX_ATTACHMENT_SIZE : maxAttachmentSize;
    }

    public void setMaxAttachmentSize(String maxAttachmentSize) {
        this.maxAttachmentSize = maxAttachmentSize;
    }

    /** True for an empty value or a whole number of KB from 0 (no limit) up. */
    public static boolean isValidMaxAttachmentSize(String value) {
        return value == null || value.trim().isEmpty() || parseMaxAttachmentSize(value) >= 0;
    }

    /**
     * {@link #getMaxAttachmentSize()} in bytes; 0 for no limit (also for an empty value), -1 when it is
     * not a whole number of KB.
     */
    public long getMaxAttachmentBytes() {
        String value = getMaxAttachmentSize().trim();
        if (value.isEmpty()) {
            return 0;
        }
        long kb = parseMaxAttachmentSize(value);
        return kb < 0 ? -1 : kb * 1024;
    }

    private static long parseMaxAttachmentSize(String value) {
        try {
            long kb = Long.parseLong(value.trim());
            return kb < 0 || kb > Long.MAX_VALUE / 1024 ? -1 : kb;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** An action this protocol supports: POP3 can only delete; unknown values are NONE. */
    private String forProtocol(String action, boolean afterProcessing) {
        if (ACTION_DELETE.equals(action)) {
            return action;
        }
        if (isImap() && (ACTION_MOVE.equals(action) || (afterProcessing && ACTION_MARK_AS_READ.equals(action)))) {
            return action;
        }
        return ACTION_NONE;
    }

    @Override
    public String getProtocol() {
        return null;
    }

    @Override
    public String getName() {
        return NAME;
    }

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host;
    }

    public String getPort() {
        return port;
    }

    public void setPort(String port) {
        this.port = port;
    }

    public boolean isUseSsl() {
        return useSsl;
    }

    public void setUseSsl(boolean useSsl) {
        this.useSsl = useSsl;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public boolean isDeleteAfterFetch() {
        return deleteAfterFetch;
    }

    public void setDeleteAfterFetch(boolean deleteAfterFetch) {
        this.deleteAfterFetch = deleteAfterFetch;
    }

    @Override
    public String toFormattedString() {
        return null;
    }

    @Override
    public PollConnectorProperties getPollConnectorProperties() {
        return pollConnectorProperties;
    }

    @Override
    public SourceConnectorProperties getSourceConnectorProperties() {
        return sourceConnectorProperties;
    }

    @Override
    public boolean canBatch() {
        return false;
    }

    @Override
    public boolean equals(Object obj) {
        return EqualsBuilder.reflectionEquals(this, obj);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(mailProtocol, host, port, useSsl, username, deleteAfterFetch, folder, unreadOnly, markAsRead,
                afterProcessingAction, moveToFolder, errorAction, errorMoveToFolder, includeHeaders,
                includeHtmlBody, includeAttachments, maxAttachmentSize);
    }

    // @formatter:off
    @Override public void migrate3_0_1(DonkeyElement element) {}
    @Override public void migrate3_0_2(DonkeyElement element) {}
    @Override public void migrate3_2_0(DonkeyElement element) {}
    @Override public void migrate3_3_0(DonkeyElement element) {}
    @Override public void migrate3_4_0(DonkeyElement element) {}
    @Override public void migrate3_5_0(DonkeyElement element) {}
    @Override public void migrate3_6_0(DonkeyElement element) {}
    @Override public void migrate3_7_0(DonkeyElement element) {}
    @Override public void migrate3_9_0(DonkeyElement element) {}
    @Override public void migrate3_11_0(DonkeyElement element) {}
    @Override public void migrate3_11_1(DonkeyElement element) {}
    @Override public void migrate3_12_0(DonkeyElement element) {}
    // @formatter:on

    @Override
    public void migrate3_1_0(DonkeyElement element) {
        super.migrate3_1_0(element);
    }

    @Override
    public Map<String, Object> getPurgedProperties() {
        Map<String, Object> purgedProperties = super.getPurgedProperties();
        purgedProperties.put("pollConnectorProperties", pollConnectorProperties.getPurgedProperties());
        purgedProperties.put("sourceConnectorProperties", sourceConnectorProperties.getPurgedProperties());
        purgedProperties.put("useSsl", useSsl);
        purgedProperties.put("deleteAfterFetch", deleteAfterFetch);
        purgedProperties.put("mailProtocol", getMailProtocol());
        purgedProperties.put("unreadOnly", unreadOnly);
        purgedProperties.put("markAsRead", markAsRead);
        purgedProperties.put("afterProcessingAction", getAfterProcessingAction());
        purgedProperties.put("errorAction", getErrorAction());
        purgedProperties.put("includeHeaders", includeHeaders);
        purgedProperties.put("includeHtmlBody", includeHtmlBody);
        purgedProperties.put("includeAttachments", includeAttachments);
        purgedProperties.put("maxAttachmentSize", getMaxAttachmentSize());
        return purgedProperties;
    }
}
