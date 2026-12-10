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
    public static final String DEFAULT_PROCESSED_FOLDER = "Processed";

    private PollConnectorProperties pollConnectorProperties;
    private SourceConnectorProperties sourceConnectorProperties;

    private String mailProtocol;
    private String host;
    private String port;
    private boolean useSsl;
    private String username;
    private String password;
    private boolean deleteAfterFetch;
    // IMAP only
    private String folder;
    private boolean unreadOnly;
    private boolean markAsRead;
    private boolean moveToFolder;
    private String processedFolder;
    private String errorFolder;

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
        moveToFolder = false;
        processedFolder = DEFAULT_PROCESSED_FOLDER;
        errorFolder = "";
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

    /** IMAP only: move a handled mail to {@link #getProcessedFolder()} instead of leaving or deleting it. */
    public boolean isMoveToFolder() {
        return moveToFolder;
    }

    public void setMoveToFolder(boolean moveToFolder) {
        this.moveToFolder = moveToFolder;
    }

    /** IMAP only: the folder handled mail is moved to with Move to folder; "Processed" when empty. */
    public String getProcessedFolder() {
        return processedFolder == null || processedFolder.trim().isEmpty() ? DEFAULT_PROCESSED_FOLDER : processedFolder;
    }

    public void setProcessedFolder(String processedFolder) {
        this.processedFolder = processedFolder;
    }

    /** IMAP only: the folder mail that could not be dispatched is moved to; empty (the default) leaves it in place. */
    public String getErrorFolder() {
        return errorFolder == null ? "" : errorFolder;
    }

    public void setErrorFolder(String errorFolder) {
        this.errorFolder = errorFolder;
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
        return java.util.Objects.hash(mailProtocol, host, port, useSsl, username, deleteAfterFetch, folder, unreadOnly, markAsRead, moveToFolder,
                processedFolder, errorFolder);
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
        purgedProperties.put("moveToFolder", moveToFolder);
        purgedProperties.put("errorFolder", !getErrorFolder().trim().isEmpty());
        return purgedProperties;
    }
}
