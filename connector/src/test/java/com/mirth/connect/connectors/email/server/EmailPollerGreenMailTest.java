/*
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
 * If a copy of the MPL was not distributed with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 */

package com.mirth.connect.connectors.email.server;

import static com.mirth.connect.connectors.email.server.EmailPoller.Result.DISPATCHED;
import static com.mirth.connect.connectors.email.server.EmailPoller.Result.FAILED;
import static com.mirth.connect.connectors.email.server.EmailPoller.Result.SKIPPED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Base64;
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
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;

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
import static com.mirth.connect.connectors.email.shared.EmailReceiverProperties.ACTION_DELETE;
import static com.mirth.connect.connectors.email.shared.EmailReceiverProperties.ACTION_MARK_AS_READ;
import static com.mirth.connect.connectors.email.shared.EmailReceiverProperties.ACTION_MOVE;
import static com.mirth.connect.connectors.email.shared.EmailReceiverProperties.ACTION_NONE;

/**
 * {@link EmailPoller#poll} against an embedded POP3/IMAP server (GreenMail): fetching, Only unread,
 * the after processing actions (none, mark as read, move, delete), the error actions, and a failed
 * dispatch that leaves the mail on the server.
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
        properties.setUnreadOnly(false);
        properties.setAfterProcessingAction(ACTION_NONE);
        properties.setErrorAction(ACTION_NONE);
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
        return poll(new EmailPoller(properties, port(properties)), accept);
    }

    private static List<String> poll(EmailPoller poller, Predicate<String> accept) throws MessagingException {
        List<String> subjects = new ArrayList<>();
        poller.poll((xml, sourceMap) -> {
            String subject = (String) sourceMap.get("subject");
            subjects.add(subject);
            return accept.test(subject) ? DISPATCHED : FAILED;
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

    /** The user's folder with that name, or null when it does not exist. */
    private MailFolder folder(String name) throws Exception {
        return greenMail.getManagers().getImapHostManager().getFolder(user, name);
    }

    private static List<String> subjects(MailFolder folder) throws Exception {
        List<String> subjects = new ArrayList<>();
        for (StoredMessage message : folder.getMessages()) {
            subjects.add(message.getMimeMessage().getSubject());
        }
        return subjects;
    }

    private static boolean seen(MailFolder folder, String subject) throws Exception {
        for (StoredMessage message : folder.getMessages()) {
            if (subject.equals(message.getMimeMessage().getSubject())) {
                return message.isSet(Flags.Flag.SEEN);
            }
        }
        throw new AssertionError("No mail with subject " + subject + " in " + folder.getName());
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
            return DISPATCHED;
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
        properties.setAfterProcessingAction(ACTION_DELETE);

        assertEquals(List.of("First", "Second"), poll(properties));
        assertEquals(0, stored().size());
        assertEquals(List.of(), poll(properties));
    }

    @Test
    void pop3FailedDispatchLeavesTheMailOnTheServer() throws Exception {
        deliver("Accepted");
        deliver("Refused");
        EmailReceiverProperties properties = pop3();
        properties.setAfterProcessingAction(ACTION_DELETE);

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
        properties.setAfterProcessingAction(ACTION_MARK_AS_READ);

        assertEquals(ACTION_NONE, properties.getAfterProcessingAction(), "POP3 has no read flag");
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

        new EmailPoller(properties, port(properties)).poll((xml, sourceMap) -> {
            maps.add(sourceMap);
            return DISPATCHED;
        });

        assertEquals(2, maps.size());
        assertEquals("INBOX", maps.get(0).get("folder"));
        assertFalse(seen("First"), "peek: fetching alone must not set SEEN");
        assertEquals(2, stored().size());
    }

    @Test
    void imapGivesTheReceivedDateAndTheHeadersWhenAskedFor() throws Exception {
        deliver("First");
        List<String> xmls = new ArrayList<>();
        List<Map<String, Object>> maps = new ArrayList<>();
        EmailReceiverProperties properties = imap();
        properties.setIncludeHeaders(true);

        new EmailPoller(properties, port(properties)).poll((xml, sourceMap) -> {
            xmls.add(xml);
            maps.add(sourceMap);
            return DISPATCHED;
        });

        String xml = xmls.get(0);
        // The IMAP internal date: when GreenMail stored the mail.
        assertFalse(xml.contains("<receivedDateIso></receivedDateIso>"), xml);
        assertFalse(((String) maps.get(0).get("receivedDate")).isEmpty());
        assertTrue(xml.contains("<header name=\"Subject\">First</header>"), xml);
        assertTrue(xml.indexOf("<messageId>&lt;") > 0, xml);
    }

    @Test
    void headersAreLeftOutByDefault() throws Exception {
        deliver("First");
        List<String> xmls = new ArrayList<>();
        EmailReceiverProperties properties = pop3();

        new EmailPoller(properties, port(properties)).poll((xml, sourceMap) -> {
            xmls.add(xml);
            return DISPATCHED;
        });

        assertFalse(xmls.get(0).contains("<headers>"), xmls.get(0));
    }

    // --- Attachments (issue 4) -----------------------------------------------------------------

    private void deliverWithPdf(String subject, byte[] pdf) throws MessagingException {
        MimeMessage message = mail(subject);
        MimeBodyPart text = new MimeBodyPart();
        text.setText("See the attached report.", "UTF-8");
        MimeBodyPart attachment = new MimeBodyPart();
        attachment.setContent(pdf, "application/pdf");
        attachment.setFileName("report.pdf");
        attachment.setDisposition(MimeBodyPart.ATTACHMENT);
        attachment.setHeader("Content-Transfer-Encoding", "base64");
        message.setContent(new MimeMultipart(text, attachment));
        message.saveChanges();
        user.deliver(message);
    }

    private static List<String> xmls(EmailPoller poller) throws MessagingException {
        List<String> xmls = new ArrayList<>();
        poller.poll((xml, sourceMap) -> {
            xmls.add(xml);
            return DISPATCHED;
        });
        return xmls;
    }

    @Test
    void imapIncludesAttachmentsWhenAskedFor() throws Exception {
        byte[] pdf = "%PDF-1.4\n\u0000\u00ff binary".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        deliverWithPdf("Report", pdf);
        EmailReceiverProperties properties = imap();
        properties.setIncludeAttachments(true);

        String xml = xmls(new EmailPoller(properties, port(properties))).get(0);

        String expected = "<attachment filename=\"report.pdf\" contentType=\"application/pdf\" size=\"" + pdf.length + "\">"
                + Base64.getEncoder().encodeToString(pdf) + "</attachment>";
        assertTrue(xml.contains(expected), xml);
        assertTrue(xml.contains("See the attached report."), xml);
    }

    @Test
    void pop3LeavesTheContentOfALargeAttachmentOut() throws Exception {
        deliverWithPdf("Report", new byte[2048 + 1]);
        EmailReceiverProperties properties = pop3();
        properties.setIncludeAttachments(true);
        properties.setMaxAttachmentSize("2");

        String xml = xmls(new EmailPoller(properties, port(properties))).get(0);

        assertTrue(xml.contains("<attachment filename=\"report.pdf\" contentType=\"application/pdf\" size=\"2049\" omitted=\"tooLarge\"/>"), xml);
    }

    @Test
    void attachmentsAreSkippedByDefault() throws Exception {
        deliverWithPdf("Report", new byte[] {1, 2, 3});
        EmailReceiverProperties properties = pop3();

        String xml = xmls(new EmailPoller(properties, port(properties))).get(0);

        assertFalse(xml.contains("<attachment"), xml);
    }

    @Test
    void invalidMaxAttachmentSizeFailsThePoll() throws Exception {
        deliver("First");
        EmailReceiverProperties properties = imap();
        properties.setIncludeAttachments(true);
        properties.setMaxAttachmentSize("10 MB");

        MessagingException e = assertThrows(MessagingException.class, () -> poll(properties));
        assertTrue(e.getMessage().contains("10 MB"), e.getMessage());
        // Nothing was dispatched or changed.
        assertFalse(seen("First"));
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
        properties.setAfterProcessingAction(ACTION_MARK_AS_READ);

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
        properties.setAfterProcessingAction(ACTION_MARK_AS_READ);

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
        properties.setAfterProcessingAction(ACTION_MARK_AS_READ);
        List<String> handled = new ArrayList<>();

        new EmailPoller(properties, port(properties)).poll((xml, sourceMap) -> {
            if ("Broken".equals(sourceMap.get("subject"))) {
                throw new IllegalStateException("dispatch failed");
            }
            handled.add((String) sourceMap.get("subject"));
            return DISPATCHED;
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
        properties.setAfterProcessingAction(ACTION_DELETE);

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

        new EmailPoller(properties, port(properties)).poll((xml, sourceMap) -> {
            maps.add(sourceMap);
            return DISPATCHED;
        });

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

    // --- IMAP: Move and the error actions (issue 7) ------------------------------------------

    private EmailReceiverProperties imapMove() {
        EmailReceiverProperties properties = imap();
        properties.setAfterProcessingAction(ACTION_MOVE);
        properties.setMoveToFolder("Processed");
        return properties;
    }

    @Test
    void imapMoveMovesHandledMailAsReadAndCreatesTheFolder() throws Exception {
        deliver("Accepted");
        deliver("Refused");
        assertNull(folder("Processed"));

        assertEquals(List.of("Accepted", "Refused"), poll(imapMove(), "Accepted"::equals));

        assertEquals(List.of("Refused"), subjects(inbox()));
        assertFalse(seen("Refused"));
        assertNotNull(folder("Processed"), "the move-to folder is created");
        assertEquals(List.of("Accepted"), subjects(folder("Processed")));
        assertTrue(seen(folder("Processed"), "Accepted"));
        // The inbox now only has what is still to be done.
        assertEquals(List.of("Refused"), poll(imapMove()));
        assertEquals(List.of("Accepted", "Refused"), subjects(folder("Processed")));
        assertEquals(List.of(), subjects(inbox()));
    }

    @Test
    void imapMoveWithCopyAndDeleteWhenMoveIsNotUsed() throws Exception {
        deliver("Accepted");
        deliver("Refused");
        EmailReceiverProperties properties = imapMove();
        properties.setMoveToFolder("Done");
        EmailPoller poller = new EmailPoller(properties, port(properties));
        poller.useMoveCommand = false;

        assertEquals(List.of("Accepted", "Refused"), poll(poller, "Accepted"::equals));

        assertEquals(List.of("Refused"), subjects(inbox()));
        assertEquals(List.of("Accepted"), subjects(folder("Done")));
        assertTrue(seen(folder("Done"), "Accepted"));
    }

    @Test
    void imapMoveUsesAnExistingFolder() throws Exception {
        MailFolder processed = greenMail.getManagers().getImapHostManager().createMailbox(user, "Processed");
        processed.appendMessage(mail("Earlier"), new Flags(), new Date());
        deliver("New");

        assertEquals(List.of("New"), poll(imapMove()));

        assertEquals(List.of("Earlier", "New"), subjects(folder("Processed")));
        assertEquals(List.of(), subjects(inbox()));
    }

    @Test
    void imapMoveToTheReadFolderFails() throws Exception {
        deliver("First");
        EmailReceiverProperties properties = imapMove();
        properties.setMoveToFolder("INBOX");

        MessagingException e = assertThrows(MessagingException.class, () -> poll(properties));
        assertTrue(e.getMessage().contains("is the folder being read"), e.getMessage());
        assertEquals(1, stored().size());
    }

    @Test
    void imapMoveWithoutAFolderFails() throws Exception {
        deliver("First");
        EmailReceiverProperties properties = imapMove();
        properties.setMoveToFolder(" ");

        MessagingException e = assertThrows(MessagingException.class, () -> poll(properties));
        assertTrue(e.getMessage().contains("Move-to folder is empty"), e.getMessage());
        assertEquals(1, stored().size());
    }

    @Test
    void imapErrorMoveReceivesMailThatCouldNotBeDispatched() throws Exception {
        deliver("Accepted");
        deliver("Refused");
        EmailReceiverProperties properties = imap();
        properties.setUnreadOnly(true);
        properties.setAfterProcessingAction(ACTION_MARK_AS_READ);
        properties.setErrorAction(ACTION_MOVE);
        properties.setErrorMoveToFolder("Error");

        assertEquals(List.of("Accepted", "Refused"), poll(properties, "Accepted"::equals));

        assertEquals(List.of("Accepted"), subjects(inbox()));
        assertTrue(seen("Accepted"));
        assertEquals(List.of("Refused"), subjects(folder("Error")));
        assertFalse(seen(folder("Error"), "Refused"), "a failed mail is not marked as read");
    }

    @Test
    void imapErrorMoveTogetherWithMove() throws Exception {
        deliver("Accepted");
        deliver("Refused");
        EmailReceiverProperties properties = imapMove();
        properties.setErrorAction(ACTION_MOVE);
        properties.setErrorMoveToFolder("Error");
        EmailPoller poller = new EmailPoller(properties, port(properties));
        poller.useMoveCommand = false;

        poll(poller, "Accepted"::equals);

        assertEquals(List.of(), subjects(inbox()));
        assertEquals(List.of("Accepted"), subjects(folder("Processed")));
        assertEquals(List.of("Refused"), subjects(folder("Error")));
    }

    @Test
    void imapErrorMoveReceivesMailWhoseHandlerThrew() throws Exception {
        deliver("Broken");
        deliver("Fine");
        EmailReceiverProperties properties = imap();
        properties.setErrorAction(ACTION_MOVE);
        properties.setErrorMoveToFolder("Error");

        new EmailPoller(properties, port(properties)).poll((xml, sourceMap) -> {
            if ("Broken".equals(sourceMap.get("subject"))) {
                throw new IllegalStateException("dispatch failed");
            }
            return DISPATCHED;
        });

        assertEquals(List.of("Fine"), subjects(inbox()));
        assertEquals(List.of("Broken"), subjects(folder("Error")));
    }

    @Test
    void imapErrorDeleteRemovesOnlyFailedMail() throws Exception {
        deliver("Accepted");
        deliver("Refused");
        EmailReceiverProperties properties = imap();
        properties.setErrorAction(ACTION_DELETE);

        poll(properties, "Accepted"::equals);

        assertEquals(List.of("Accepted"), subjects(inbox()));
    }

    @Test
    void imapSkippedMailStaysWhereItIs() throws Exception {
        deliver("First");
        EmailReceiverProperties properties = imapMove();
        properties.setErrorAction(ACTION_MOVE);
        properties.setErrorMoveToFolder("Error");

        new EmailPoller(properties, port(properties)).poll((xml, sourceMap) -> SKIPPED);

        assertEquals(List.of("First"), subjects(inbox()));
        assertEquals(List.of(), subjects(folder("Processed")));
        assertEquals(List.of(), subjects(folder("Error")));
    }

    @Test
    void imapErrorMoveToTheReadFolderFails() throws Exception {
        EmailReceiverProperties properties = imap();
        properties.setErrorAction(ACTION_MOVE);
        properties.setErrorMoveToFolder("INBOX");

        assertThrows(MessagingException.class, () -> poll(properties));
    }

    @Test
    void imapChannelSavedBeforeTheActionsKeepsDeleteAfterFetch() throws Exception {
        deliver("First");
        EmailReceiverProperties properties = imap();
        properties.setAfterProcessingAction(null); // as XStream leaves it for an older channel
        properties.setDeleteAfterFetch(true);

        poll(properties);

        assertEquals(List.of(), subjects(inbox()));
    }

    @Test
    void pop3IgnoresMoveAndErrorMove() throws Exception {
        deliver("Accepted");
        deliver("Refused");
        EmailReceiverProperties properties = pop3();
        properties.setAfterProcessingAction(ACTION_MOVE);
        properties.setErrorAction(ACTION_MOVE);
        properties.setErrorMoveToFolder("Error");

        assertEquals(List.of("Accepted", "Refused"), poll(properties, "Accepted"::equals));

        assertEquals(List.of("Accepted", "Refused"), subjects(inbox()));
        assertNull(folder("Processed"));
        assertNull(folder("Error"));
    }

    @Test
    void pop3ErrorDeleteRemovesOnlyFailedMail() throws Exception {
        deliver("Accepted");
        deliver("Refused");
        EmailReceiverProperties properties = pop3();
        properties.setErrorAction(ACTION_DELETE);

        poll(properties, "Accepted"::equals);

        assertEquals(List.of("Accepted"), subjects(inbox()));
    }

    // --- Test Connection -----------------------------------------------------------------------

    private String testConnection(EmailReceiverProperties properties) throws MessagingException {
        properties.setPort(String.valueOf(port(properties)));
        return EmailPoller.testConnection(properties);
    }

    @Test
    void pop3TestConnectionCountsTheMails() throws Exception {
        deliver("One");
        deliver("Two");

        String result = testConnection(pop3());

        assertTrue(result.startsWith("Connected to the POP3 server 127.0.0.1:"), result);
        assertTrue(result.contains("logged in as " + USER), result);
        assertTrue(result.endsWith("The mailbox has 2 mails."), result);
        assertEquals(2, stored().size());
    }

    @Test
    void imapTestConnectionCountsUnreadAndChangesNothing() throws Exception {
        deliver("Read");
        deliver("New");
        inbox().getMessages().get(0).setFlag(Flags.Flag.SEEN, true);
        EmailReceiverProperties properties = imap();
        properties.setAfterProcessingAction(ACTION_MOVE);
        properties.setMoveToFolder("Processed");
        properties.setErrorAction(ACTION_MOVE);
        properties.setErrorMoveToFolder("Error");
        greenMail.getManagers().getImapHostManager().createMailbox(user, "Error");

        String result = testConnection(properties);

        assertTrue(result.contains("Folder \"INBOX\": 2 mails, 1 unread."), result);
        assertTrue(result.contains("Move-to folder \"Processed\" does not exist yet; it is created on the first poll."), result);
        assertFalse(result.contains("Error move-to folder"), result);
        assertNull(folder("Processed"));
        assertFalse(seen("New"));
    }

    @Test
    void imapTestConnectionWithAMissingFolderFails() {
        EmailReceiverProperties properties = imap();
        properties.setFolder("Missing");

        MessagingException e = assertThrows(MessagingException.class, () -> testConnection(properties));

        assertTrue(e.getMessage().startsWith("Logged in to the IMAP server 127.0.0.1:"), e.getMessage());
        assertTrue(e.getMessage().endsWith("but the folder \"Missing\" does not exist"), e.getMessage());
    }

    @Test
    void testConnectionWithAWrongPasswordFails() {
        for (EmailReceiverProperties properties : List.of(pop3(), imap())) {
            properties.setPassword("wrong");

            MessagingException e = assertThrows(MessagingException.class, () -> testConnection(properties));

            assertTrue(e.getMessage().contains("but the login as " + USER + " failed"), e.getMessage());
            assertFalse(e.getMessage().contains("wrong"), e.getMessage());
        }
    }

    @Test
    void testConnectionToAPortWithoutServerFails() throws Exception {
        EmailReceiverProperties properties = pop3();
        int closedPort;
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        properties.setPort(String.valueOf(closedPort));

        MessagingException e = assertThrows(MessagingException.class, () -> EmailPoller.testConnection(properties));

        assertTrue(e.getMessage().startsWith("Could not connect to the POP3 server 127.0.0.1:" + closedPort + " without SSL: "),
                e.getMessage());
        assertTrue(EmailPoller.reason(e).startsWith(e.getMessage()), EmailPoller.reason(e));
    }

    @Test
    void testConnectionChecksHostAndPort() {
        EmailReceiverProperties noHost = pop3();
        noHost.setHost(" ");
        assertEquals("Enter the host name of the mail server",
                assertThrows(MessagingException.class, () -> EmailPoller.testConnection(noHost)).getMessage());

        EmailReceiverProperties badPort = pop3();
        badPort.setPort("99999");
        assertEquals("Invalid port \"99999\"; enter a number from 1 to 65535",
                assertThrows(MessagingException.class, () -> EmailPoller.testConnection(badPort)).getMessage());
    }

    @Test
    void reasonFollowsTheCauses() {
        Exception e = new MessagingException("Couldn't connect to host, port: mail.invalid, 993",
                new java.net.UnknownHostException("mail.invalid"));

        assertEquals("Couldn't connect to host, port: mail.invalid, 993: unknown host mail.invalid", EmailPoller.reason(e));
    }
}
