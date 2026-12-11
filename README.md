# Email Reader for Eclipse OIE

A **source connector type** for [Eclipse Open Integration Engine](https://openintegrationengine.org/) (tested on **4.6.0**) that polls a **POP3 or IMAP** mailbox and hands every mail to the channel as a small plain-text XML document. Choose "Email Reader" as the Source of a channel in the Swing client or the web administrator and pick the protocol (POP3 or IMAP) in its settings.

> Community extension. It is not part of, or endorsed by, the Eclipse OIE project.

The extension lives in [`connector/`](connector).

## What you get

- "Email Reader" in the Source connector type list of the **Swing client** and the **web administrator**.
- Settings per channel: protocol (POP3 or IMAP), host, port, SSL, username, password, for IMAP the folder and *Only unread*, an *After Processing* section like the File Reader's (*After processing action* and *Error action*: none, delete or, for IMAP, mark as read or move to a folder), plus the engine's standard polling settings (interval, schedule, source queue, response, ...). The default polling interval is **60 seconds**.
- A **Test Connection** button next to *Host*, like the File Reader's *Test Read*: the engine connects and logs in to the mail server with the settings as they are in the form (not yet saved), opens the folder that is read and shows how many mails are waiting, or why it failed (unknown host, connection refused, SSL, wrong login, missing IMAP folder). It changes nothing on the server.
- Every mail is dispatched into the channel as one raw message:

```xml
<email>
  <subject>Lab result 12345</subject>
  <from>lab@example.org</from>
  <to>intake@example.org</to>
  <cc>archive@example.org</cc>
  <replyTo>desk@lab.example.org</replyTo>
  <messageId>&lt;abc123@lab.example.org&gt;</messageId>
  <sentDate>Thu Sep 17 08:12:00 CEST 2026</sentDate>
  <sentDateIso>2026-09-17T08:12:00+02:00</sentDateIso>
  <receivedDate>Thu Sep 17 08:12:05 CEST 2026</receivedDate>
  <receivedDateIso>2026-09-17T08:12:05+02:00</receivedDateIso>
  <body><![CDATA[ ...plain text... ]]></body>
</email>
```

- Every element is always there; it is empty when the mail has no value (no *Cc*, no *Reply-To*, no *Date*, ...). Before 3.2, `<sentDate>` held the text `null` for a mail without a *Date* header.
- Addresses are the bare addresses, comma separated.
- `sentDate` and `receivedDate` use Java's date format, as `sentDate` always did, so existing transformers keep working. `sentDateIso` and `receivedDateIso` are the same dates in ISO 8601 with the offset of the engine's time zone, easy to parse in a transformer: `java.time.OffsetDateTime.parse(msg['sentDateIso'].toString())`.
- `receivedDate` is when the mail arrived: for IMAP the date the server stored it; POP3 has no such date, so there it comes from the newest `Received` header (empty when the mail has none).
- With **Include All Headers** set to *Yes* the message also has every header of the mail, in order, for special cases such as `X-` headers from a sending system:

  ```xml
    <headers>
      <header name="Received">from relay.example.org by mx.example.org; Thu, 17 Sep 2026 06:12:05 +0000</header>
      <header name="X-Sender-System">LIS</header>
      ...
    </headers>
  ```

  In a transformer: `msg['headers']['header'].(@name == 'X-Sender-System').toString()`.
- With **HTML Body** set to *Include as well* the message also has the original HTML of the mail, after the plain-text body, for mail whose structure (tables with results, links) matters:

  ```xml
    <body><![CDATA[ ...plain text... ]]></body>
    <htmlBody><![CDATA[<html><body><table>...</table></body></html>]]></htmlBody>
  ```

  `<body>` stays the same plain text as with *Convert to text*. In a `multipart/alternative` mail the HTML version is taken; in other mails the first HTML part that is not an attachment. A mail without HTML gets an empty `<htmlBody>`. Characters illegal in XML are removed; nothing else is changed. In a transformer: `var html = msg['htmlBody'].toString();`.
- With **Attachments** set to *Include* the message also has every attachment of the mail, base64 encoded, after the body:

  ```xml
    <attachments>
      <attachment filename="result-12345.pdf" contentType="application/pdf" size="48213">JVBERi0xLjQK...</attachment>
      <attachment filename="scan.tiff" contentType="image/tiff" size="31457280" omitted="tooLarge"/>
    </attachments>
  ```

  `size` is the size of the file in bytes. An attachment larger than *Max attachment size* is listed with `omitted="tooLarge"` and without its content, so a huge file does not end up in the message database. A mail without attachments gets an empty `<attachments/>`. An attachment is a part marked as attachment (`Content-Disposition: attachment`), or a file without a `Content-Disposition` that is not text and not an image the HTML body shows. Inline parts, such as the images in an HTML mail, stay skipped. An attached mail (`.eml`) is one attachment with its raw text.

  In a transformer, e.g. to write the PDF to a file or hand it to a destination:

  ```javascript
  for each (var attachment in msg['attachments']['attachment']) {
      if (attachment.@contentType == 'application/pdf' && attachment.@omitted.length() == 0) {
          var bytes = FileUtil.decode(attachment.toString());
          FileUtil.write('/data/pdf/' + attachment.@filename, false, bytes);
      }
  }
  ```

The body is plain text only: in a `multipart/alternative` mail the `text/plain` part wins, HTML is converted to text only when there is no plain-text part, attachments (also with *Include*: they go in `<attachments>`) and other non-text parts are skipped, illegal XML characters are removed. Set the channel's **inbound data type** to XML (or Raw) to parse it in a transformer.

### Source map

The mail details are also put in the **source map** of every message, so filters and destinations can use them without parsing the XML. They are visible in the message browser under *Mappings* → *Source Map*.

| Variable | Contents | Example |
|---|---|---|
| `subject` | subject (decoded) | `Lab result 12345` |
| `from` | sender address(es), comma separated | `lab@lab.example.org` |
| `to` | *To* address(es), comma separated | `intake@example.org` |
| `cc` | *Cc* address(es), comma separated | `archive@example.org` |
| `replyTo` | *Reply-To* address(es), comma separated | `desk@lab.example.org` |
| `messageId` | the `Message-ID` header | `<abc123@lab.example.org>` |
| `sentDate` | sent date in ISO 8601, in the server's time zone | `2026-09-17T08:12:00+02:00` |
| `receivedDate` | received date in ISO 8601 (see above), in the server's time zone | `2026-09-17T08:12:05+02:00` |
| `mailbox` | the mailbox that was polled (`username@host`) | `intake@imap.example.org` |
| `folder` | *IMAP only.* the folder that was polled | `INBOX` |

A value the mail does not have (no subject, no date) is an empty string, so a filter does not need a null check:

```javascript
return $('from').indexOf('@lab.example.org') > -1;
```

The `<sentDate>` in the XML keeps its old format, so existing transformers keep working; use `<sentDateIso>` for the ISO 8601 date.

## Install

0. Or install it from the [OIE Community Store](https://github.com/gibson9583/oie-community-store), where it is listed as **Email Reader**.
1. Download `email-reader-connector-<version>.zip` from the [Releases](../../releases) page (or build it, see below).
2. Settings -> Extensions -> **Install Extension**, choose the zip, restart the engine.
3. Restart the Swing client. In the web administrator do a hard refresh (Ctrl+F5).
4. Create a channel and choose **Email Reader** as the source connector type.

When upgrading within 3.x, install the new zip over the old one and restart. If the installer refuses, uninstall the old version first and restart.

**Upgrading from 2.x:** the connector was called "POP3 Reader" until 2.1.0 and is now "Email Reader" (new extension folder `email-reader`, new class names). Uninstall the old "POP3 Reader" extension first and restart the engine, install 3.0.0, and recreate the channels that used it: the settings of a channel are stored under the connector name and class, so they cannot be carried over.

### Administrator launchers

Since 3.1.2 the plugin's jars are signed with the X Connections code-signing certificate. The certificate is self-signed. Launchers differ in how they treat that:

- **The Open Integration Engine launcher and the BridgeLink launcher** don't check jar signatures and load the plugin as it is. We advise using one of these.
- **The Mirth Connect Administrator Launcher (MCAL)** from NextGen is not open source. It checks every jar and only trusts NextGen's own certificates and certificates from a public certificate authority. It refuses self-signed jars, and unsigned ones from older versions, with this error:

  ```
  Error verifying entry "META-INF/MANIFEST.MF" in JAR file emailreader-client.jar
  ```

  To use MCAL anyway, add this line to `launcher.vmoptions` in the MCAL folder (by default `C:Program FilesMirth Connect Administrator Launcher`; editing it needs administrator rights), then restart MCAL:

  ```
  -Dallow-self-signed
  ```

  Starting MCAL with `--allow-self-signed` (or `-k`) does the same. MCAL then accepts jars signed with any self-signed certificate, from any server, so only do this on machines that connect to servers you trust. Versions before 3.1.2 are unsigned and fail in MCAL even with this option.

## Settings

| Setting | Meaning | Default |
|---|---|---|
| Protocol | `POP3` or `IMAP` | `POP3` |
| Host | mail server, e.g. `pop.provider.com` or `imap.provider.com` | *(empty)* |
| Port | POP3: 995 (SSL) or 110. IMAP: 993 (SSL) or 143. A default port follows the protocol and SSL choice; a custom port is left alone | `995` |
| Use SSL | POP3S / IMAPS (encrypted connection) | on |
| Username / Password | mailbox credentials (stored in the channel, like any connector password) | *(empty)* |
| Folder | *IMAP only.* Folder to read | `INBOX` |
| Only unread | *IMAP only.* Fetch only mails that are not marked as read | on |
| Include All Headers | also put every header of the mail in a `<headers>` element of the message | No |
| HTML body | *Convert to text*: only the plain-text `<body>`, HTML converted to text when the mail has no text part. *Include as well*: also the original HTML in an `<htmlBody>` element | Convert to text |
| Attachments | *Skip*: only the text of the mail is in the message. *Include*: also every attachment, base64 encoded, in an `<attachments>` element | Skip |
| Max attachment size (KB) | *With Include.* A larger attachment is listed without its content. `0` is no limit | `10240` (10 MB) |
| **After Processing** | | |
| After processing action | what happens to a mail once it was handed to the channel. *None*: it stays as it is. *Mark as read* (IMAP): together with *Only unread* every mail is fetched once. *Move* (IMAP): to the *Move-to folder*, marked as read. *Delete*: removed from the server | IMAP: *Mark as read*; POP3: **None** |
| Move-to folder | *IMAP, with Move.* Folder handled mail is moved to, e.g. `Processed` or `INBOX/Processed` (use the server's folder separator). Created when it does not exist; must not be the folder that is read | `Processed` |
| Error action | what happens to a mail that could not be read or handed to the channel. *None*: it stays and is tried again on the next poll. *Move* (IMAP): to the *Error move-to folder*. *Delete*: removed from the server, so the mail is lost | None |
| Error move-to folder | *IMAP, with Move.* Folder failed mail is moved to. Created when it does not exist; must not be the folder that is read | `Error` |
| Polling | the engine's standard polling settings | every 60 s |

**Test Connection** (next to *Host*) tries the settings before you deploy. The test runs on the engine, not on your computer, so it checks what the channel will see: DNS, firewall and certificates of the server. A success reads like *Connected to the IMAP server imap.provider.com:993 with SSL and logged in as intake. Folder "INBOX": 12 mails, 3 unread.* For IMAP with *Move* it also says when a move-to folder does not exist yet (the first poll creates it). Nothing is read, marked, moved, deleted or created. Values like `${variable}` are not replaced, the same as when the channel polls.

## Important behavior

- **Set the source's inbound data type to XML** (or Raw). A new channel starts with HL7 v2.x, which does not fit the `<email>` XML: the engine then parses the mail as HL7, and the message browser can log `[Fatal Error] ... The content of elements must consist of well-formed character data or markup.` Choose XML under *Set Data Types* on the Summary tab (or the source's transformer) before you deploy. If the destination needs HL7, build it in the transformer and set only the outbound data type to HL7 v2.x.
- **POP3 has no memory of processed mail.** With the after processing action *None*, every poll dispatches every mail in the mailbox again. Test with a small test mailbox and choose *Delete* once the channel works.
- **IMAP remembers what it has read.** With the defaults (*Only unread* on, after processing action *Mark as read*) every mail is fetched exactly once and stays in the mailbox as a read mail. A mail is only marked as read after the channel accepted it; a mail that could not be dispatched stays unread and is tried again on the next poll. Reading a mail does not mark it as read by itself.
- If you turn *Only unread* off and neither mark, move nor delete, every poll dispatches every mail in the folder again.
- **IMAP folders as a work queue.** With the after processing action *Move*, handled mail goes to the move-to folder as read; with the error action *Move*, mail that could not be dispatched goes to the error move-to folder instead of being tried again on every poll. Moving uses IMAP `MOVE` when the server supports it, otherwise copy and delete. When a move-to folder cannot be created, the poll fails with a clear error and no mail is touched.
- **Channels from earlier versions** keep their behaviour: *Delete after fetch* becomes the action *Delete*, *Mark as read* the action *Mark as read*, otherwise *None*; the error action is *None*.
- **"Handled" means dispatched.** A mail is marked, moved or deleted after it was accepted by the channel, not after the channel finished processing it. If dispatching fails the mail stays on the server and is tried again on the next poll.
- One mailbox (and for IMAP one folder) per channel.
- IMAP uses a plain connection or IMAPS. STARTTLS and OAuth2 logins are not supported.

## Logging

The default `log4j2.properties` uses `rootLogger = ERROR`, so normal messages are hidden. Errors of a poll are always shown in the dashboard's error log and `mirth.log`. To see more, add to `<OIE_HOME>/conf/log4j2.properties` and restart:

```
logger.emailc.name = com.mirth.connect.connectors.email
logger.emailc.level = INFO
```

## Build

Requirements: a JDK 11+ (the runtime bundled with the engine, `<OIE_HOME>/jre`, includes `javac` and works as `JAVA_HOME`) and Maven 3.9+.

1. Install the engine jars into your local Maven repository under the coordinates `connector/pom.xml` expects:

   ```bash
   mvn install:install-file -Dfile="<OIE_HOME>/server-lib/mirth-server.jar"        -DgroupId=com.mirth.connect -DartifactId=server-api    -Dversion=4.6.0 -Dpackaging=jar
   mvn install:install-file -Dfile="<OIE_HOME>/server-lib/donkey/donkey-server.jar" -DgroupId=com.mirth.connect -DartifactId=donkey-server -Dversion=4.6.0 -Dpackaging=jar
   mvn install:install-file -Dfile="<OIE_HOME>/server-lib/donkey/donkey-model.jar"  -DgroupId=com.mirth.connect -DartifactId=donkey-model  -Dversion=4.6.0 -Dpackaging=jar
   mvn install:install-file -Dfile="<OIE_HOME>/client-lib/mirth-client.jar"         -DgroupId=com.mirth.connect -DartifactId=client        -Dversion=4.6.0 -Dpackaging=jar
   mvn install:install-file -Dfile="<OIE_HOME>/client-lib/mirth-client-core.jar"    -DgroupId=com.mirth.connect -DartifactId=client-core   -Dversion=4.6.0 -Dpackaging=jar
   ```

2. Build:

   ```bash
   cd connector
   mvn clean package
   ```

   This produces `connector/target/email-reader-connector-<version>.zip`:

   ```
   email-reader/
   ├── source.xml
   ├── emailreader-shared.jar     (settings class, used by server and clients)
   ├── emailreader-server.jar     (receiver + POP3/IMAP poller)
   ├── emailreader-client.jar     (Swing settings panel)
   ├── webadmin/                  (web administrator panel: plugin.json + web/plugin.js)
   └── lib/                       (jakarta.mail, angus-mail and their activation libraries)
   ```

## Design notes (for developers)

The [development guide](docs/development.md) covers building, a poll step by step, POP3 and IMAP, the mail libraries, the settings panels, testing and releasing in detail. In short:

- **Package name.** The settings class must live under `com.mirth.connect.connectors.*`. The engine's XStream security allow-list only accepts that family of packages, and a class outside it makes the Swing client fail to read any channel that uses the connector (and freeze while reporting it). That is why this connector does not use a `com.matthy...` package.
- **Folder name = `path`.** The `path` attribute in `source.xml` (`email-reader`) must equal the extension folder name; the client download servlet and the web-admin loader both build URLs from it.
- **Web administrator.** `webadmin/web/plugin.js` registers the panel with `platform.registerConnectorPanel("Email Reader", "SOURCE", ...)`. Engine-hosted web plugins are loaded as a single module, so it imports only the bare `@oie/web-ui` specifier and reads `platform.React` at render time.
- Mail parts are read through streams instead of `getContent()`, to avoid the mailcap clash with the engine's older `jakarta.mail 1.6.7` / `javax.activation`.

## License

[Mozilla Public License 2.0](LICENSE).
