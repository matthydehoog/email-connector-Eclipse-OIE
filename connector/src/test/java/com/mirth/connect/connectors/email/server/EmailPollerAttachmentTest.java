/*
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
 * If a copy of the MPL was not distributed with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 */

package com.mirth.connect.connectors.email.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.Base64;
import java.util.Properties;

import javax.xml.parsers.DocumentBuilderFactory;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** {@link EmailPoller#toXml} with Attachments set to Include: the {@code <attachments>} element. */
class EmailPollerAttachmentTest {

    private static final ZoneId AMSTERDAM = ZoneId.of("Europe/Amsterdam");

    /** "%PDF-1.4\n" followed by every byte value, so the decoding must be binary safe. */
    private static final byte[] PDF = pdf();

    private static final String HEADERS = "Message-ID: <1@example.org>\n"
            + "Date: Thu, 17 Sep 2026 08:12:00 +0200\n"
            + "From: lab@example.org\n"
            + "To: intake@example.org\n"
            + "Subject: Result\n"
            + "MIME-Version: 1.0\n";

    private static byte[] pdf() {
        byte[] header = "%PDF-1.4\n".getBytes(StandardCharsets.US_ASCII);
        byte[] pdf = new byte[header.length + 256];
        System.arraycopy(header, 0, pdf, 0, header.length);
        for (int i = 0; i < 256; i++) {
            pdf[header.length + i] = (byte) i;
        }
        return pdf;
    }

    /** The PDF as a mail would carry it: base64 in lines of 76 characters. */
    private static String pdfBase64() {
        return Base64.getMimeEncoder(76, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(PDF);
    }

    private static MimeMessage parse(String raw) throws Exception {
        return new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(raw.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8)));
    }

    private static String xml(MimeMessage message, long maxBytes) throws Exception {
        return EmailPoller.toXml(message, AMSTERDAM, false, true, maxBytes);
    }

    /** The attachment elements of the XML, which must be well-formed. */
    private static NodeList attachments(String xml) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
                .getElementsByTagName("attachment");
    }

    private static Element attachment(String xml, int index) throws Exception {
        return (Element) attachments(xml).item(index);
    }

    /** Like FileUtil.decode in a transformer. */
    private static byte[] decode(Element attachment) {
        return Base64.getMimeDecoder().decode(attachment.getTextContent());
    }

    private static MimeMessage mailWithPdf() throws Exception {
        return parse(HEADERS
                + "Content-Type: multipart/mixed; boundary=\"b\"\n"
                + "\n"
                + "--b\n"
                + "Content-Type: text/plain; charset=UTF-8\n"
                + "\n"
                + "See the attached report.\n"
                + "--b\n"
                + "Content-Type: application/pdf; name=\"report.pdf\"\n"
                + "Content-Disposition: attachment; filename=\"report.pdf\"\n"
                + "Content-Transfer-Encoding: base64\n"
                + "\n"
                + pdfBase64() + "\n"
                + "--b--\n");
    }

    @Test
    void pdfAttachmentDecodesToTheOriginalBytes() throws Exception {
        String xml = xml(mailWithPdf(), 0);

        assertEquals(1, attachments(xml).getLength(), xml);
        Element pdf = attachment(xml, 0);
        assertEquals("report.pdf", pdf.getAttribute("filename"));
        assertEquals("application/pdf", pdf.getAttribute("contentType"));
        assertEquals(String.valueOf(PDF.length), pdf.getAttribute("size"));
        assertFalse(pdf.hasAttribute("omitted"));
        assertArrayEquals(PDF, decode(pdf));
        // One line of base64, after the body.
        assertTrue(xml.indexOf("<attachments>") > xml.indexOf("</body>"), xml);
        assertFalse(pdf.getTextContent().contains("\n"));
    }

    @Test
    void skipGivesExactlyTheXmlOfEarlierVersions() throws Exception {
        MimeMessage message = mailWithPdf();
        String skipped = EmailPoller.toXml(message, AMSTERDAM, false, false, 0);

        assertEquals(EmailPoller.toXml(message, AMSTERDAM, false), skipped);
        assertFalse(skipped.contains("attachment"), skipped);
        // Only the attachments element is added; the rest stays as it is.
        String included = xml(message, 0);
        assertEquals(skipped, included.replaceAll("(?s)  <attachments>.*</attachments>\n", ""));
    }

    @Test
    void mailWithoutAttachmentsGetsAnEmptyElement() throws Exception {
        String xml = xml(parse(HEADERS + "Content-Type: text/plain\n\nJust text\n"), 0);

        assertTrue(xml.contains("  <attachments/>\n"), xml);
        assertEquals(0, attachments(xml).getLength());
    }

    @Test
    void inlinePartsAreSkippedUnlessMarkedAsAttachment() throws Exception {
        MimeMessage message = parse(HEADERS
                + "Content-Type: multipart/mixed; boundary=\"outer\"\n"
                + "\n"
                + "--outer\n"
                + "Content-Type: multipart/related; boundary=\"related\"\n"
                + "\n"
                + "--related\n"
                + "Content-Type: text/html; charset=UTF-8\n"
                + "\n"
                + "<p>Logo: <img src=\"cid:logo@example.org\"></p>\n"
                + "--related\n"
                + "Content-Type: image/png; name=\"logo.png\"\n"
                + "Content-ID: <logo@example.org>\n"
                + "Content-Transfer-Encoding: base64\n"
                + "\n"
                + "iVBORw0KGgo=\n"
                + "--related\n"
                + "Content-Type: image/png; name=\"photo.png\"\n"
                + "Content-Disposition: inline; filename=\"photo.png\"\n"
                + "Content-Transfer-Encoding: base64\n"
                + "\n"
                + "iVBORw0KGgo=\n"
                + "--related--\n"
                + "--outer\n"
                + "Content-Type: text/csv; charset=UTF-8; name=\"export.csv\"\n"
                + "Content-Disposition: attachment; filename=\"export.csv\"\n"
                + "\n"
                + "id;value\n"
                + "1;2\n"
                + "--outer\n"
                // An older mailer: a file without Content-Disposition.
                + "Content-Type: application/hl7-v2; name=\"result.hl7\"\n"
                + "\n"
                + "MSH|^~\\&|LAB\n"
                + "--outer--\n");

        String xml = xml(message, 0);

        assertEquals(2, attachments(xml).getLength(), xml);
        Element csv = attachment(xml, 0);
        assertEquals("export.csv", csv.getAttribute("filename"));
        assertEquals("text/csv", csv.getAttribute("contentType"));
        assertEquals("id;value\r\n1;2", new String(decode(csv), StandardCharsets.UTF_8));
        Element hl7 = attachment(xml, 1);
        assertEquals("result.hl7", hl7.getAttribute("filename"));
        assertEquals("MSH|^~\\&|LAB", new String(decode(hl7), StandardCharsets.UTF_8));
        assertFalse(xml.contains("logo.png") || xml.contains("photo.png"), xml);
        // The text attachment stays out of the body, as before.
        assertFalse(xml.contains("id;value\n1;2</body>"), xml);
    }

    @Test
    void attachmentLargerThanTheMaximumIsListedWithoutContent() throws Exception {
        String xml = xml(mailWithPdf(), PDF.length - 1);

        Element pdf = attachment(xml, 0);
        assertEquals("report.pdf", pdf.getAttribute("filename"));
        assertEquals(String.valueOf(PDF.length), pdf.getAttribute("size"));
        assertEquals("tooLarge", pdf.getAttribute("omitted"));
        assertEquals("", pdf.getTextContent());
    }

    @Test
    void attachmentOfExactlyTheMaximumIsIncluded() throws Exception {
        Element pdf = attachment(xml(mailWithPdf(), PDF.length), 0);

        assertFalse(pdf.hasAttribute("omitted"));
        assertArrayEquals(PDF, decode(pdf));
    }

    @Test
    void encodedFileNamesAreDecodedAndEscaped() throws Exception {
        MimeMessage message = parse(HEADERS
                + "Content-Type: multipart/mixed; boundary=\"b\"\n"
                + "\n"
                + "--b\n"
                + "Content-Type: application/pdf\n"
                + "Content-Disposition: attachment; filename=\"=?UTF-8?Q?Befund_M=C3=BCller.pdf?=\"\n"
                + "\n"
                + "x\n"
                + "--b\n"
                + "Content-Type: application/octet-stream\n"
                + "Content-Disposition: attachment; filename*=UTF-8''%C3%A4%20%22quoted%22%20%26%20%3Cmore%3E.bin\n"
                + "\n"
                + "y\n"
                + "--b\n"
                + "Content-Disposition: attachment\n"
                + "\n"
                + "z\n"
                + "--b--\n");

        String xml = xml(message, 0);

        assertEquals("Befund Müller.pdf", attachment(xml, 0).getAttribute("filename"));
        assertEquals("ä \"quoted\" & <more>.bin", attachment(xml, 1).getAttribute("filename"));
        // No name and no Content-Type: still an attachment, as text/plain (the MIME default).
        assertEquals("", attachment(xml, 2).getAttribute("filename"));
        assertEquals("text/plain", attachment(xml, 2).getAttribute("contentType"));
    }

    @Test
    void attachedMailIsOneAttachmentWithItsRawText() throws Exception {
        String inner = "Subject: Forwarded\n"
                + "Content-Type: multipart/mixed; boundary=\"inner\"\n"
                + "\n"
                + "--inner\n"
                + "Content-Type: application/pdf; name=\"inner.pdf\"\n"
                + "Content-Disposition: attachment; filename=\"inner.pdf\"\n"
                + "\n"
                + "x\n"
                + "--inner--\n";
        MimeMessage message = parse(HEADERS
                + "Content-Type: multipart/mixed; boundary=\"b\"\n"
                + "\n"
                + "--b\n"
                + "Content-Type: text/plain\n"
                + "\n"
                + "Forwarding\n"
                + "--b\n"
                + "Content-Type: message/rfc822\n"
                + "Content-Disposition: attachment; filename=\"forwarded.eml\"\n"
                + "\n"
                + inner
                + "--b--\n");

        String xml = xml(message, 0);

        assertEquals(1, attachments(xml).getLength(), xml);
        Element eml = attachment(xml, 0);
        assertEquals("forwarded.eml", eml.getAttribute("filename"));
        assertEquals("message/rfc822", eml.getAttribute("contentType"));
        assertTrue(new String(decode(eml), StandardCharsets.UTF_8).startsWith("Subject: Forwarded\r\n"));
    }
}
