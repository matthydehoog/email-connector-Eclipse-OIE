/*
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
 * If a copy of the MPL was not distributed with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 */

package com.mirth.connect.connectors.email.shared;

import static com.mirth.connect.connectors.email.shared.EmailReceiverProperties.ACTION_DELETE;
import static com.mirth.connect.connectors.email.shared.EmailReceiverProperties.ACTION_MARK_AS_READ;
import static com.mirth.connect.connectors.email.shared.EmailReceiverProperties.ACTION_MOVE;
import static com.mirth.connect.connectors.email.shared.EmailReceiverProperties.ACTION_NONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;


/** The after processing and error actions of {@link EmailReceiverProperties}, including channels saved before they existed. */
class EmailReceiverPropertiesTest {

    /** A channel as XStream loads it when it was saved before the actions existed. */
    private static EmailReceiverProperties saved(String protocol, boolean deleteAfterFetch, boolean markAsRead) {
        EmailReceiverProperties properties = new EmailReceiverProperties();
        properties.setMailProtocol(protocol);
        properties.setAfterProcessingAction(null);
        properties.setErrorAction(null);
        properties.setDeleteAfterFetch(deleteAfterFetch);
        properties.setMarkAsRead(markAsRead);
        return properties;
    }

    @Test
    void newChannelsMarkAsReadAndLeaveFailedMail() {
        EmailReceiverProperties imap = new EmailReceiverProperties();
        imap.setMailProtocol(EmailReceiverProperties.MAIL_IMAP);
        assertEquals(ACTION_MARK_AS_READ, imap.getAfterProcessingAction());
        assertEquals(ACTION_NONE, imap.getErrorAction());
        assertEquals("Processed", imap.getMoveToFolder());
        assertEquals("Error", imap.getErrorMoveToFolder());
        // No headers element unless asked for; channels saved before the setting load false as well.
        assertFalse(imap.isIncludeHeaders());
        // Attachments are skipped unless asked for; then up to 10 MB each.
        assertFalse(imap.isIncludeAttachments());
        assertEquals("10240", imap.getMaxAttachmentSize());
        assertEquals(10240L * 1024, imap.getMaxAttachmentBytes());
        // POP3 has no read flag.
        assertEquals(ACTION_NONE, new EmailReceiverProperties().getAfterProcessingAction());
    }

    @Test
    void olderImapChannelsKeepTheirBehaviour() {
        assertEquals(ACTION_DELETE, saved(EmailReceiverProperties.MAIL_IMAP, true, true).getAfterProcessingAction());
        assertEquals(ACTION_MARK_AS_READ, saved(EmailReceiverProperties.MAIL_IMAP, false, true).getAfterProcessingAction());
        assertEquals(ACTION_NONE, saved(EmailReceiverProperties.MAIL_IMAP, false, false).getAfterProcessingAction());
        assertEquals(ACTION_NONE, saved(EmailReceiverProperties.MAIL_IMAP, false, true).getErrorAction());
    }

    @Test
    void olderPop3ChannelsKeepTheirBehaviour() {
        assertEquals(ACTION_DELETE, saved(EmailReceiverProperties.MAIL_POP3, true, false).getAfterProcessingAction());
        assertEquals(ACTION_NONE, saved(EmailReceiverProperties.MAIL_POP3, false, false).getAfterProcessingAction());
        assertEquals(ACTION_NONE, saved(null, false, true).getAfterProcessingAction());
    }

    @Test
    void pop3OnlyDeletes() {
        EmailReceiverProperties properties = new EmailReceiverProperties();
        properties.setAfterProcessingAction(ACTION_MOVE);
        properties.setErrorAction(ACTION_MOVE);
        assertEquals(ACTION_NONE, properties.getAfterProcessingAction());
        assertEquals(ACTION_NONE, properties.getErrorAction());
        properties.setErrorAction(ACTION_DELETE);
        assertEquals(ACTION_DELETE, properties.getErrorAction());
    }

    @Test
    void theActionKeepsTheOlderSettingsInStepForADowngrade() {
        EmailReceiverProperties properties = new EmailReceiverProperties();
        properties.setAfterProcessingAction(ACTION_DELETE);
        assertTrue(properties.isDeleteAfterFetch());
        assertFalse(properties.isMarkAsRead());
        properties.setAfterProcessingAction(ACTION_MOVE);
        assertFalse(properties.isDeleteAfterFetch());
        assertTrue(properties.isMarkAsRead());
        properties.setAfterProcessingAction(ACTION_NONE);
        assertFalse(properties.isDeleteAfterFetch());
        assertFalse(properties.isMarkAsRead());
    }

    @Test
    void moveToFoldersOfOlderChannelsGetTheDefaults() {
        EmailReceiverProperties properties = saved(EmailReceiverProperties.MAIL_IMAP, false, true);
        properties.setMoveToFolder(null);
        properties.setErrorMoveToFolder(null);
        assertEquals("Processed", properties.getMoveToFolder());
        assertEquals("Error", properties.getErrorMoveToFolder());
        // A pre-release build stored Move to folder as Yes/No.
        properties.setMoveToFolder("false");
        assertEquals("Processed", properties.getMoveToFolder());
        properties.setMoveToFolder("Done");
        assertEquals("Done", properties.getMoveToFolder());
    }

    @Test
    void maxAttachmentSize() {
        EmailReceiverProperties properties = new EmailReceiverProperties();
        properties.setMaxAttachmentSize(null);
        assertEquals("10240", properties.getMaxAttachmentSize());
        properties.setMaxAttachmentSize(" 5 ");
        assertEquals(5 * 1024, properties.getMaxAttachmentBytes());
        properties.setMaxAttachmentSize("0");
        assertEquals(0, properties.getMaxAttachmentBytes());
        properties.setMaxAttachmentSize("");
        assertEquals(0, properties.getMaxAttachmentBytes());
        properties.setMaxAttachmentSize("1.5");
        assertEquals(-1, properties.getMaxAttachmentBytes());
        properties.setMaxAttachmentSize("-1");
        assertEquals(-1, properties.getMaxAttachmentBytes());

        assertTrue(EmailReceiverProperties.isValidMaxAttachmentSize(""));
        assertTrue(EmailReceiverProperties.isValidMaxAttachmentSize("0"));
        assertTrue(EmailReceiverProperties.isValidMaxAttachmentSize("20480"));
        assertFalse(EmailReceiverProperties.isValidMaxAttachmentSize("10 MB"));
        assertFalse(EmailReceiverProperties.isValidMaxAttachmentSize("-5"));
    }

    @Test
    void htmlBodyIsConvertedToTextByDefault() {
        // Also the value of a channel saved before the setting existed (XStream leaves the primitive false).
        assertFalse(new EmailReceiverProperties().isIncludeHtmlBody());
        EmailReceiverProperties properties = new EmailReceiverProperties();
        properties.setIncludeHtmlBody(true);
        assertTrue(properties.isIncludeHtmlBody());
        assertFalse(properties.equals(new EmailReceiverProperties()));
    }
}
