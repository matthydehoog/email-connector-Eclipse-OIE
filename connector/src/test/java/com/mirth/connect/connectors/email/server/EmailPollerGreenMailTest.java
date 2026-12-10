/*
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
 * If a copy of the MPL was not distributed with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 */

package com.mirth.connect.connectors.email.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Predicate;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.Flags;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.icegreen.greenmail.imap.ImapHostManager;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.store.MailFolder;
import com.icegreen.greenmail.store.StoredMessage;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.ServerSetup;
import com.icegreen.greenmail.util.ServerSetupTest;
import com.mirth.connect.connectors.email.shared.EmailReceiverProperties;

/**
 * {@link EmailPoller#poll} against an embedded POP3/IMAP server (GreenMail): fetching, Only unread,
 * Mark as read, Delete after fetch, and a failed dispatch that leaves the mail on the server.
 * Every test gets a fresh server on free ports.
 */
class EmailPollerGreenMailTest {

    private static final String USER = "intake";
    private static final String PASSWORD = "secret";
    private static final String ADDRESS = "intake@localhost";

    @RegisterExtension
    static final GreenMailExtension greenMail = new GreenMailExtension(
            ServerSetup.dynamicPort(new ServerSetup[] {ServerSetupTest.POP3, ServerSetupTest.IMAP}));

    private GreenMailUser user;

    @BeforeEach
    void createUser() {
        user = greenMail.setUser(ADDRESS, USER, PASSWORD);
    }

    // --- helpers -------------------------------------------------------------------------------

    private static MimeMessage mail(String subject) throws MessagingException {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        message.setFrom(new InternetAddress("lab@example.org"));
        message.setRecipient(Message.RecipientType.TO, new InternetAddress(ADDRESS));
        message.setSentDate(new Date());
        message.setSubject(subject);
        message.setText("Body of " + subject, "UTF-8");
        message.saveChanges();
        return message;
    }

    private void deliver(String subject) throws MessagingException {
        user.deliver(mail(subject));
    }

    private EmailReceiverProperties properties(String protocol) {
        EmailReceiverProperties properties = new EmailReceiverProperties();
        properties.setMailProtocol(protocol);
        properties.setHost("127.0.0.1");
        properties.setUseSsl(false);
        properties.setUsername(USER);
        properties.setPassword(PASSWORD);
        properties.setDeleteAfterFetch(false);
        properties.setUnreadOnly(false);
        properties.setMarkAsRead(false);
        return properties;
    }

    private EmailReceiverProperties pop3() {
        return properties(EmailReceiverProperties.MAIL_POP3);
    }

    private EmailReceiverProperties imap() {
        return properties(EmailReceiverProperties.MAIL_IMAP);
    }

    private int port(EmailReceiverProperties properties) {
        return properties.isImap() ? greenMail.getImap().getPort() : greenMail.getPop3().getPort();
    }

    /** Polls once; the handler accepts the mails for which {@code accept} holds. Returns the subjects seen. */
    private List<String> poll(EmailReceiverProperties properties, Predicate<String> accept) throws MessagingException {
        List<String> subjects = new ArrayList<>();
        new EmailPoller(properties, port(properties)).poll((xml, sourceMap) -> {
            String subject = (String) sourceMap.get("subject");
            subjects.add(subject);
            return accept.test(subject);
        });
        return subjects;
    }

    private List<String> poll(EmailReceiverProperties properties) throws MessagingException {
        return poll(properties, subject -> true);
    }

    private MailFolder inbox() throws Exception {
        ImapHostManager manager = greenMail.getManagers().getImapHostManager();
        return manager.getInbox(user);
    }

    private List<StoredMessage> stored() throws Exception {
        return inbox().getMessages();
    }

    private boolean seen(String subject) throws Exception {
        for (StoredMessage message : stored()) {
            if (subject.equals(message.getMimeMessage().getSubject())) {
                return message.isSet(Flags.Flag.SEEN);
            }
        }
        throw new AssertionError("No stored mail with subject " + subject);
    }

    private void markSeen(String subject) throws Exception {
        for (StoredMessage message : stored()) {
            if (subject.equals(message.getMimeMessage().getSubject())) {
                message.setFlag(Flags.Flag.SEEN, true);
            }
        }
    }

    // --- POP3 ----------------------------------------------------------------------------------

    @Test
    void pop3FetchesEveryMailWithXmlAndSourceMap() throws Exception {
        deliver("First");
        deliver("Second");
        List<String> xmls = new ArrayList<>();
        List<Map<String, Object>> maps = new ArrayList<>();
        EmailReceiverProperties properties = pop3();

        new EmailPoller(properties, port(properties)).poll((xml, sourceMap) -> {
            xmls.add(xml);
            maps.add(sourceMap);
            return true;
        });

        assertEquals(2, xmls.size());
        assertTrue(xmls.get(0).contains("<subject>First</subject>"), xmls.get(0));
        assertTrue(xmls.get(0).contains("<body><![CDATA[Body of First]]></body>"), xmls.get(0));
        assertEquals("lab@example.org", maps.get(0).get("from"));
        assertEquals(ADDRESS, maps.get(0).get("to"));
        assertEquals(USER + "@127.0.0.1", maps.get(0).get("mailbox"));
        assertFalse(maps.get(0).containsKey("folder"));
    }

    @Test
    void pop3WithoutDeleteFetchesTheSameMailsAgain() throws Exception {
        deliver("First");
        deliver("Second");

        assertEquals(List.of("First", "Second"), poll(pop3()));
        assertEquals(List.of("First", "Second"), poll(pop3()));
        assertEquals(2, stored().size());
    }

    @Test
    void pop3DeleteAfterFetchEmptiesTheMailbox() throws Exception {
        deliver("First");
        deliver("Second");
        EmailReceiverProperties properties = pop3();
        properties.setDeleteAfterFetch(true);

        assertEquals(List.of("First", "Second"), poll(properties));
        assertEquals(0, stored().size());
        assertEquals(List.of(), poll(properties));
    }

    @Test
    void pop3FailedDispatchLeavesTheMailOnTheServer() throws Exception {
        deliver("Accepted");
        deliver("Refused");
        EmailReceiverProperties properties = pop3();
        properties.setDeleteAfterFetch(true);

        assertEquals(List.of("Accepted", "Refused"), poll(properties, "Accepted"::equals));
        assertEquals(List.of("Refused"), poll(properties, subject -> false));
        assertEquals(1, stored().size());
    }

    @Test
    void pop3IgnoresOnlyUnreadAndMarkAsRead() throws Exception {
        deliver("First");
        markSeen("First");
        EmailReceiverProperties properties = pop3();
        properties.setUnreadOnly(true);
        properties.setMarkAsRead(true);

        assertEquals(List.of("First"), poll(properties));
        assertEquals(List.of("First"), poll(properties));
    }

    @Test
    void pop3WrongPasswordFails() throws Exception {
        deliver("First");
        EmailReceiverProperties properties = pop3();
        properties.setPassword("wrong");

        assertThrows(AuthenticationFailedException.class, () -> poll(properties));
        assertEquals(1, stored().size());
    }

    // --- IMAP ----------------------------------------------------------------------------------

    @Test
    void imapFetchesAllMailsAndReadingDoesNotMarkThemRead() throws Exception {
        deliver("First");
        deliver("Second");
        markSeen("Second");
        List<Map<String, Object>> maps = new ArrayList<>();
        EmailReceiverProperties properties = imap();

        new EmailPoller(properties, port(properties)).poll((xml, sourceMap) -> maps.add(sourceMap));

        assertEquals(2, maps.size());
        assertEquals("INBOX", maps.get(0).get("folder"));
        assertFalse(seen("First"), "peek: fetching alone must not set SEEN");
        assertEquals(2, stored().size());
    }

    @Test
    void imapOnlyUnreadSkipsReadMails() throws Exception {
        deliver("Read");
        deliver("Unread");
        markSeen("Read");
        EmailReceiverProperties properties = imap();
        properties.setUnreadOnly(true);

        assertEquals(List.of("Unread"), poll(properties));
        // Mark as read is off, so the unread mail comes again.
        assertEquals(List.of("Unread"), poll(properties));
    }

    @Test
    void imapMarkAsReadSetsSeenAfterDispatch() throws Exception {
        deliver("First");
        deliver("Second");
        EmailReceiverProperties properties = imap();
        properties.setUnreadOnly(true);
        properties.setMarkAsRead(true);

        assertEquals(List.of("First", "Second"), poll(properties));
        assertTrue(seen("First"));
        assertTrue(seen("Second"));
        assertEquals(List.of(), poll(properties));
        assertEquals(2, stored().size());
    }

    @Test
    void imapFailedDispatchLeavesTheMailUnread() throws Exception {
        deliver("Accepted");
        deliver("Refused");
        EmailReceiverProperties properties = imap();
        properties.setUnreadOnly(true);
        properties.setMarkAsRead(true);

        assertEquals(List.of("Accepted", "Refused"), poll(properties, "Accepted"::equals));
        assertTrue(seen("Accepted"));
        assertFalse(seen("Refused"));
        assertEquals(List.of("Refused"), poll(properties));
    }

    @Test
    void imapHandlerExceptionLeavesThatMailAndContinues() throws Exception {
        deliver("Broken");
        deliver("Fine");
        EmailReceiverProperties properties = imap();
        properties.setUnreadOnly(true);
        properties.setMarkAsRead(true);
        List<String> handled = new ArrayList<>();

        new EmailPoller(properties, port(properties)).poll((xml, sourceMap) -> {
            if ("Broken".equals(sourceMap.get("subject"))) {
                throw new IllegalStateException("dispatch failed");
            }
            handled.add((String) sourceMap.get("subject"));
            return true;
        });

        assertEquals(List.of("Fine"), handled);
        assertFalse(seen("Broken"));
        assertTrue(seen("Fine"));
    }

    @Test
    void imapDeleteAfterFetchRemovesOnlyDispatchedMails() throws Exception {
        deliver("Accepted");
        deliver("Refused");
        EmailReceiverProperties properties = imap();
        properties.setDeleteAfterFetch(true);
        properties.setMarkAsRead(true); // ignored when deleting

        assertEquals(List.of("Accepted", "Refused"), poll(properties, "Accepted"::equals));
        assertEquals(1, stored().size());
        assertFalse(seen("Refused"));
    }

    @Test
    void imapReadsTheConfiguredFolder() throws Exception {
        ImapHostManager manager = greenMail.getManagers().getImapHostManager();
        MailFolder lab = manager.createMailbox(user, "Lab");
        lab.appendMessage(mail("In Lab"), new Flags(), new Date());
        deliver("In INBOX");
        EmailReceiverProperties properties = imap();
        properties.setFolder("Lab");
        List<Map<String, Object>> maps = new ArrayList<>();

        new EmailPoller(properties, port(properties)).poll((xml, sourceMap) -> maps.add(sourceMap));

        assertEquals(1, maps.size());
        assertEquals("In Lab", maps.get(0).get("subject"));
        assertEquals("Lab", maps.get(0).get("folder"));
    }

    @Test
    void imapMissingFolderFails() throws Exception {
        EmailReceiverProperties properties = imap();
        properties.setFolder("NoSuchFolder");

        assertThrows(MessagingException.class, () -> poll(properties));
    }
}
