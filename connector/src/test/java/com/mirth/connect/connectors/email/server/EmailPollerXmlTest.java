/*
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
 * If a copy of the MPL was not distributed with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 */

package com.mirth.connect.connectors.email.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.Date;
import java.util.Properties;

import javax.xml.parsers.DocumentBuilderFactory;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** {@link EmailPoller#toXml}: the message XML and its body for the common mail shapes and charsets. */
class EmailPollerXmlTest {

    private static final ZoneId AMSTERDAM = ZoneId.of("Europe/Amsterdam");

    private static final String HEADERS = "Message-ID: <1@example.org>\n"
            + "Date: Thu, 17 Sep 2026 08:12:00 +0200\n"
            + "From: \"Lab\" <lab@example.org>\n"
            + "To: intake@example.org, Second <second@example.org>\n"
            + "Subject: Result\n"
            + "MIME-Version: 1.0\n";

    /** Parses a mail written with \n line endings; {@code charset} encodes the whole text. */
    private static MimeMessage parse(String raw, Charset charset) throws Exception {
        return parse(raw.replace("\n", "\r\n").getBytes(charset));
    }

    private static MimeMessage parse(String raw) throws Exception {
        return parse(raw, StandardCharsets.UTF_8);
    }

    private static MimeMessage parse(byte[] raw) throws Exception {
        return new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
    }

    private static String xml(MimeMessage message) throws Exception {
        return EmailPoller.toXml(message);
    }

    private static Document document(String xml) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    /** The text of one element of the XML, which must be well-formed. */
    private static String element(String xml, String name) throws Exception {
        return document(xml).getElementsByTagName(name).item(0).getTextContent();
    }

    private static String body(MimeMessage message) throws Exception {
        return element(xml(message), "body");
    }

    @Test
    void plainMailGivesTheWholeDocument() throws Exception {
        MimeMessage message = parse(HEADERS
                + "Content-Type: text/plain; charset=UTF-8\n"
                + "\n"
                + "Hello,\n"
                + "\n"
                + "the result is ready.\n");

        assertEquals("<email>\n"
                + "  <subject>Result</subject>\n"
                + "  <from>lab@example.org</from>\n"
                + "  <to>intake@example.org, second@example.org</to>\n"
                + "  <cc></cc>\n"
                + "  <replyTo></replyTo>\n"
                + "  <messageId>&lt;1@example.org&gt;</messageId>\n"
                + "  <sentDate>" + message.getSentDate() + "</sentDate>\n"
                + "  <sentDateIso>2026-09-17T08:12:00+02:00</sentDateIso>\n"
                + "  <receivedDate></receivedDate>\n"
                + "  <receivedDateIso></receivedDateIso>\n"
                + "  <body><![CDATA[Hello,\n\nthe result is ready.]]></body>\n"
                + "</email>\n", EmailPoller.toXml(message, AMSTERDAM, false));
    }

    @Test
    void htmlOnlyMailIsConvertedToText() throws Exception {
        MimeMessage message = parse(HEADERS
                + "Content-Type: text/html; charset=UTF-8\n"
                + "\n"
                + "<html><head><style>p{}</style></head><body><p>Hello</p><p>Result &amp; more</p></body></html>\n");

        assertEquals("Hello\nResult & more", body(message));
    }

    @Test
    void alternativePrefersPlainText() throws Exception {
        MimeMessage message = parse(HEADERS
                + "Content-Type: multipart/alternative; boundary=\"b1\"\n"
                + "\n"
                + "--b1\n"
                + "Content-Type: text/html; charset=UTF-8\n"
                + "\n"
                + "<p>HTML version</p>\n"
                + "--b1\n"
                + "Content-Type: text/plain; charset=UTF-8\n"
                + "\n"
                + "Plain version\n"
                + "--b1--\n");

        assertEquals("Plain version", body(message));
    }

    @Test
    void alternativeFallsBackToHtmlWithoutPlainText() throws Exception {
        MimeMessage message = parse(HEADERS
                + "Content-Type: multipart/alternative; boundary=\"b1\"\n"
                + "\n"
                + "--b1\n"
                + "Content-Type: text/plain; charset=UTF-8\n"
                + "\n"
                + "   \n"
                + "--b1\n"
                + "Content-Type: text/html; charset=UTF-8\n"
                + "\n"
                + "<p>HTML version</p>\n"
                + "--b1--\n");

        assertEquals("HTML version", body(message));
    }

    @Test
    void mixedJoinsTextPartsAndSkipsAttachments() throws Exception {
        MimeMessage message = parse(HEADERS
                + "Content-Type: multipart/mixed; boundary=\"outer\"\n"
                + "\n"
                + "--outer\n"
                + "Content-Type: multipart/alternative; boundary=\"inner\"\n"
                + "\n"
                + "--inner\n"
                + "Content-Type: text/plain; charset=UTF-8\n"
                + "\n"
                + "First part\n"
                + "--inner\n"
                + "Content-Type: text/html; charset=UTF-8\n"
                + "\n"
                + "<p>First part as HTML</p>\n"
                + "--inner--\n"
                + "--outer\n"
                + "Content-Type: text/plain; charset=UTF-8; name=\"report.txt\"\n"
                + "Content-Disposition: attachment; filename=\"report.txt\"\n"
                + "\n"
                + "Attached text must not be in the body\n"
                + "--outer\n"
                + "Content-Type: application/pdf; name=\"report.pdf\"\n"
                + "Content-Transfer-Encoding: base64\n"
                + "\n"
                + "JVBERi0xLjQK\n"
                + "--outer\n"
                + "Content-Type: text/plain; charset=UTF-8\n"
                + "Content-Disposition: inline\n"
                + "\n"
                + "Second part\n"
                + "--outer--\n");

        String body = body(message);
        assertEquals("First part\nSecond part", body);
        assertFalse(body.contains("Attached"));
    }

    @Test
    void latin1BodyIsDecodedWithItsCharset() throws Exception {
        MimeMessage message = parse(HEADERS
                + "Content-Type: text/plain; charset=ISO-8859-1\n"
                + "\n"
                + "Grüße aus Köln, café\n", StandardCharsets.ISO_8859_1);

        assertEquals("Grüße aus Köln, café", body(message));
    }

    @Test
    void windows1252BodyIsDecodedWithItsCharset() throws Exception {
        MimeMessage message = parse(HEADERS
                + "Content-Type: text/plain; charset=windows-1252\n"
                + "\n"
                + "Price: €10 – “quoted”\n", Charset.forName("windows-1252"));

        assertEquals("Price: €10 – “quoted”", body(message));
    }

    @Test
    void quotedPrintableAndBase64AreDecoded() throws Exception {
        MimeMessage message = parse(HEADERS
                + "Content-Type: multipart/mixed; boundary=\"b1\"\n"
                + "\n"
                + "--b1\n"
                + "Content-Type: text/plain; charset=ISO-8859-1\n"
                + "Content-Transfer-Encoding: quoted-printable\n"
                + "\n"
                + "M=FCller=20\n"
                + "--b1\n"
                + "Content-Type: text/plain; charset=UTF-8\n"
                + "Content-Transfer-Encoding: base64\n"
                + "\n"
                + "w4Ryemlu\n" // "Ärzin" in UTF-8
                + "--b1--\n");

        assertEquals("Müller\nÄrzin", body(message));
    }

    @Test
    void missingCharsetMeansUtf8() throws Exception {
        MimeMessage message = parse(HEADERS
                + "Content-Type: text/plain\n"
                + "\n"
                + "Ünïcödé ✓\n");

        assertEquals("Ünïcödé ✓", body(message));
    }

    @Test
    void unknownCharsetFallsBackToUtf8() throws Exception {
        MimeMessage message = parse(HEADERS
                + "Content-Type: text/plain; charset=x-no-such-charset\n"
                + "\n"
                + "Ünïcödé ✓\n");

        assertEquals("Ünïcödé ✓", body(message));
    }

    @Test
    void encodedSubjectIsDecodedAndHeadersAreEscaped() throws Exception {
        MimeMessage message = parse("From: lab@example.org\n"
                + "Subject: =?ISO-8859-1?Q?R=E9sultat_<1>_&_more?=\n"
                + "Content-Type: text/plain\n"
                + "\n"
                + "x\n");

        String xml = xml(message);
        assertTrue(xml.contains("<subject>Résultat &lt;1&gt; &amp; more</subject>"), xml);
        assertEquals("Résultat <1> & more", element(xml, "subject"));
    }

    @Test
    void cdataEndInTheBodyStaysWellFormed() throws Exception {
        MimeMessage message = parse(HEADERS
                + "Content-Type: text/plain; charset=UTF-8\n"
                + "\n"
                + "before ]]> after <tag> & done\n");

        assertEquals("before ]]> after <tag> & done", body(message));
    }

    @Test
    void controlCharactersAreRemovedFromBodyAndSubject() throws Exception {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        raw.write(("Subject: a\u0001b\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\nx\u0000y\u000bz\r\n")
                .getBytes(StandardCharsets.UTF_8));
        MimeMessage message = parse(raw.toByteArray());

        String xml = xml(message);
        assertEquals("ab", element(xml, "subject"));
        assertEquals("xyz", element(xml, "body"));
    }

    @Test
    void missingHeadersGiveEmptyElements() throws Exception {
        MimeMessage message = parse("Content-Type: text/plain\n\nbody\n");

        String xml = xml(message);
        assertEquals("", element(xml, "subject"));
        assertEquals("", element(xml, "from"));
        assertEquals("", element(xml, "to"));
        assertEquals("", element(xml, "cc"));
        assertEquals("", element(xml, "replyTo"));
        assertEquals("", element(xml, "messageId"));
        assertEquals("", element(xml, "sentDate"));
        assertEquals("", element(xml, "sentDateIso"));
        assertEquals("", element(xml, "receivedDate"));
        assertEquals("", element(xml, "receivedDateIso"));
        assertEquals("body", element(xml, "body"));
        assertEquals(0, document(xml).getElementsByTagName("headers").getLength());
    }

    @Test
    void ccReplyToAndReceivedDateAreFilled() throws Exception {
        MimeMessage message = parse("Received: from relay.example.org by mx.example.org;\n"
                + "        Thu, 17 Sep 2026 06:15:30 +0000\n"
                + "Received: from lab.example.org by relay.example.org; Thu, 17 Sep 2026 06:14:00 +0000\n"
                + HEADERS
                + "Cc: Copy <copy@example.org>, other@example.org\n"
                + "Reply-To: Desk <desk@example.org>\n"
                + "Content-Type: text/plain\n"
                + "\n"
                + "body\n");

        String xml = EmailPoller.toXml(message, AMSTERDAM, false);
        assertEquals("copy@example.org, other@example.org", element(xml, "cc"));
        assertEquals("desk@example.org", element(xml, "replyTo"));
        assertEquals("<1@example.org>", element(xml, "messageId"));
        assertEquals("2026-09-17T08:12:00+02:00", element(xml, "sentDateIso"));
        // POP3 has no received date: the newest (top) Received header gives it.
        assertEquals("2026-09-17T08:15:30+02:00", element(xml, "receivedDateIso"));
        assertEquals(EmailPoller.receivedDate(message).toString(), element(xml, "receivedDate"));
        assertEquals(message.getSentDate().toString(), element(xml, "sentDate"));
        assertEquals("2026-09-17T06:12:00Z", element(EmailPoller.toXml(message, ZoneId.of("UTC"), false), "sentDateIso"));
    }

    @Test
    void imapReceivedDateWinsOverTheReceivedHeader() throws Exception {
        Date internalDate = Date.from(java.time.Instant.parse("2026-09-17T06:20:00Z"));
        MimeMessage message = new MimeMessage(parse("Received: by mx.example.org; Thu, 17 Sep 2026 06:15:30 +0000\n"
                + HEADERS + "Content-Type: text/plain\n\nbody\n")) {
            @Override
            public Date getReceivedDate() {
                return internalDate;
            }
        };

        assertEquals("2026-09-17T08:20:00+02:00", element(EmailPoller.toXml(message, AMSTERDAM, false), "receivedDateIso"));
    }

    @Test
    void unreadableReceivedHeaderGivesNoDate() throws Exception {
        MimeMessage message = parse("Received: from somewhere without a date\nContent-Type: text/plain\n\nbody\n");

        assertEquals("", element(EmailPoller.toXml(message, AMSTERDAM, false), "receivedDateIso"));
    }

    @Test
    void headersElementHasEveryHeaderInOrder() throws Exception {
        MimeMessage message = parse(HEADERS
                + "X-Sender-System: LIS <prod> & co\n"
                + "X-Folded: first\n"
                + "  second\n"
                + "X-Encoded: =?UTF-8?Q?caf=C3=A9?=\n"
                + "Content-Type: text/plain\n"
                + "\n"
                + "body\n");

        String xml = EmailPoller.toXml(message, AMSTERDAM, true);
        NodeList headers = ((Element) document(xml).getElementsByTagName("headers").item(0)).getElementsByTagName("header");
        assertEquals(10, headers.getLength());
        assertEquals("Message-ID", ((Element) headers.item(0)).getAttribute("name"));
        assertEquals("<1@example.org>", headers.item(0).getTextContent());
        Element sender = (Element) headers.item(6);
        assertEquals("X-Sender-System", sender.getAttribute("name"));
        assertEquals("LIS <prod> & co", sender.getTextContent());
        // Unfolding only removes the line break (RFC 5322).
        assertEquals("first  second", headers.item(7).getTextContent());
        assertEquals("café", headers.item(8).getTextContent());
        assertEquals("Content-Type", ((Element) headers.item(9)).getAttribute("name"));
        // The headers come before the body, which is still there.
        assertTrue(xml.indexOf("</headers>") < xml.indexOf("<body>"));
        assertEquals("body", element(xml, "body"));
    }
}
