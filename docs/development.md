# Development guide

This guide is for people who build, change or release the Email Reader. For using the connector in a channel, see the [README](../README.md).

## Contents

- [Repository layout](#repository-layout)
- [Building](#building)
- [How the connector is put together](#how-the-connector-is-put-together)
- [A poll, step by step](#a-poll-step-by-step)
- [POP3 and IMAP](#pop3-and-imap)
- [From mail to message](#from-mail-to-message)
- [The mail libraries](#the-mail-libraries)
- [Properties and saved channels](#properties-and-saved-channels)
- [The settings panels](#the-settings-panels)
- [Logging and errors](#logging-and-errors)
- [Testing](#testing)
- [Trying it in OIE](#trying-it-in-oie)
- [GitHub workflows](#github-workflows)
- [Releasing](#releasing)
- [Conventions](#conventions)

## Repository layout

| Path | What it is |
| --- | --- |
| `connector/pom.xml` | The Maven project. Build from `connector/`. |
| `connector/src/main/java/.../email/shared/` | `EmailReceiverProperties`: the settings, used by the server and both administrators, and `EmailConnectorServletInterface`, the Test Connection service. `emailreader-shared.jar`. |
| `connector/src/main/java/.../email/server/` | `EmailReceiver` (the source connector), `EmailPoller` (POP3/IMAP) and `EmailConnectorServlet` (Test Connection). `emailreader-server.jar`. |
| `connector/src/main/java/.../email/client/` | `EmailReader`, the Swing settings panel. `emailreader-client.jar`. |
| `connector/src/main/resources/source.xml` | The connector descriptor the engine reads. |
| `connector/src/test/` | JUnit 5 tests. |
| `connector/webadmin/` | The settings panel for the OIE web administrator (`plugin.json`, `web/plugin.js`). |
| `connector/assembly.xml` | How the extension zip is laid out. |
| `oie.json` | The manifest for the OIE Community Store catalog. |
| `.github/` | The build, catalog and Jira workflows and their scripts. |

`...` is `com/mirth/connect/connectors`.

## Building

### Prerequisites

- **JDK 11 or later.** The engine's own runtime (`<OIE_HOME>/jre`) includes `javac` and works as `JAVA_HOME`.
- **Maven 3.9** or later.
- **The OIE engine jars** in your local Maven repository, version `oie.version` from `connector/pom.xml` (now 4.6.0). They are not in Maven Central. On Linux or macOS, `bash .github/scripts/install-oie-jars.sh 4.6.0` downloads the engine release from GitHub and installs them (the build workflow does the same). Or install them from an OIE installation:

```bash
OIE_HOME="/opt/openintegrationengine"   # or "C:/Program Files/OpenIntegrationEngine"
install() {
  mvn install:install-file -Dfile="$OIE_HOME/$2" -DgroupId=com.mirth.connect -DartifactId="$1" -Dversion=4.6.0 -Dpackaging=jar
}
install server-api    server-lib/mirth-server.jar
install donkey-server server-lib/donkey/donkey-server.jar
install donkey-model  server-lib/donkey/donkey-model.jar
install client        client-lib/mirth-client.jar
install client-core   client-lib/mirth-client-core.jar
```

### Build

```bash
cd connector
mvn clean package
```

The result is `connector/target/email-reader-connector-<version>.zip`. `package` runs all tests first, including the GreenMail POP3/IMAP tests (see [Testing](#testing)); add `-DskipTests` to skip them, or `-o` to build offline. Build against another engine version with `-Doie.version=4.7.0` once its jars are installed.

### Signing

Some Administrator launchers refuse extension jars that are not signed, so releases sign the shared, server and client jars (`maven-jarsigner-plugin`, just before the zip is made) with the X Connections code-signing key: a self-signed certificate, timestamped by DigiCert so the signature stays valid after the certificate expires.

The Mirth Connect Administrator Launcher (MCAL, NextGen, not open source) refuses self-signed jars unless it runs with `-Dallow-self-signed` in its `launcher.vmoptions`; the OIE and BridgeLink launchers don't check signatures. See *Administrator launchers* in the README.

Signing is off unless a keystore is given:

```bash
mvn clean package -Dsign.keystore=/path/to/codesign.p12 -Dsign.storepass=...
```

or with `sign.skip=false`, `sign.keystore` and `sign.storepass` in a profile of `~/.m2/settings.xml`. The password can also come from the `SIGN_STOREPASS` environment variable, which is how the release workflow passes it. The alias is `x-connections` (`-Dsign.alias` to change it). The build verifies the signatures and fails if one is missing. Check a zip by hand with `jarsigner -verify -certs emailreader-client.jar`.

For a version tag, `build.yml` builds and signs the release zip in the `release` environment, with the secrets `SIGNING_KEYSTORE_BASE64` (the PKCS12 file in base64) and `SIGNING_STOREPASS`. Without them the tag build fails, so a release is never published unsigned. To release by hand instead, build on a machine that has the key and check the zip with `jarsigner` before you publish it. The keystore itself is never committed.

### What is in the zip

`maven-jar-plugin` makes three jars out of one source tree, by package; `assembly.xml` puts them in the zip together with the mail libraries:

```
email-reader/
├── source.xml
├── emailreader-shared.jar      email/shared/**
├── emailreader-server.jar      email/server/**
├── emailreader-client.jar      email/client/**
├── webadmin/                   the web administrator panel
└── lib/                        jakarta.mail-api, jakarta.activation-api, angus-mail, angus-activation
```

The folder name `email-reader` must equal the `path` attribute in `source.xml`: the engine's client download servlet and the web administrator build URLs from it.

## How the connector is put together

`source.xml` (a `connectorMetaData`) tells the engine about the connector:

| Element | Value | Purpose |
| --- | --- | --- |
| `name` | `Email Reader` | The name in the connector type list. Must equal `EmailReceiverProperties.NAME`. |
| `sharedClassName` | `...email.shared.EmailReceiverProperties` | The settings class. |
| `serverClassName` | `...email.server.EmailReceiver` | The source connector. |
| `clientClassName` | `...email.client.EmailReader` | The Swing settings panel. |
| `library` | the three jars and the four `lib/` jars | What the engine puts on the classpath, per side. |
| `apiProvider` | `SERVLET_INTERFACE` `...email.shared.EmailConnectorServletInterface`, `SERVER_CLASS` `...email.server.EmailConnectorServlet` | The Test Connection service in the engine's REST API (see [Test Connection](#test-connection)). |
| `type` | `SOURCE` | A source connector only. |
| `mirthVersion` | `4.6.0,4.7.0` | The engine versions it may load on. |

The classes:

| Class | Role |
| --- | --- |
| `EmailReceiverProperties` | The settings. Extends `ConnectorProperties` and implements the poll and source connector property interfaces, so the engine adds its standard polling and source settings. |
| `EmailReceiver` | A `PollConnector`. On each poll it creates an `EmailPoller`, dispatches every mail into the channel, and reports status and errors. |
| `EmailPoller` | Connects, reads, converts and marks or deletes. It has **no dependency on the engine**, so it can be tested on its own. |
| `EmailReader` | The Swing `ConnectorSettingsPanel`. |
| `EmailConnectorServletInterface` / `EmailConnectorServlet` | The Test Connection service: `POST /api/connectors/emailreader/_testConnection`. |

**The package and the names are the connector's identity.** The settings class must be in the `com.mirth.connect.connectors.*` family: the engine's XStream allow-list only accepts that family, and a class outside it makes the Swing client fail, and freeze, on any channel that uses the connector. A channel stores the connector name and the class names, so renaming any of them breaks existing channels. That is what happened when "POP3 Reader" became "Email Reader" in 3.0.0; users had to recreate their channels.

## A poll, step by step

The engine calls `EmailReceiver.poll()` on the schedule of the polling settings (60 seconds by default):

1. Status **Reading** in the dashboard.
2. Parse the port; an invalid port is an error event, and the poll ends.
3. `new EmailPoller(properties, port).poll(this::dispatchMail)`:
   1. Build the JavaMail `Properties` for `pop3`, `pop3s`, `imap` or `imaps`, with 15 second connect and read timeouts.
   2. Connect, open the folder (POP3: `INBOX`; IMAP: the configured folder), read-write only when an action is not *None*. For IMAP, look up the move-to folders the actions need and create them when missing.
   3. Get the messages: all of them, or for IMAP with *Only unread* the ones without the `SEEN` flag.
   4. For each message: build the XML and the source map, call the handler, and apply the *after processing action* when it returned `DISPATCHED`, the *error action* when it returned `FAILED` or threw, and nothing when it returned `SKIPPED`.
   5. Close the folder (expunging when a mail was flagged `DELETED`) and the store.
4. `dispatchMail` dispatches a `RawMessage` with the XML and the source map. It returns `DISPATCHED` when the engine accepted the message, `SKIPPED` when the connector is stopping and `FAILED` when the engine refused it (`ChannelException`). `finishDispatch` is always called.
5. Any failure of the poll as a whole (connection, login, folder) is an error event in the dashboard and `mirth.log`.
6. Status **Idle**.

Key behaviour:

- **"Handled" means dispatched**, not processed: a mail is marked or deleted once the channel accepted it, which with a source queue is before the destinations ran.
- **One bad mail does not stop the poll.** An exception for one message is logged and that mail stays on the server; the loop continues.
- **No connection is kept** between polls.

## POP3 and IMAP

| | POP3 | IMAP |
| --- | --- | --- |
| Folder | Always `INBOX` | *Folder* (default `INBOX`) |
| Which mails | All in the mailbox | All, or only unread (`FlagTerm` on `SEEN`) |
| After processing action | *None* or *Delete* | *None*, *Mark as read* (`SEEN`), *Move* (to the move-to folder, as read) or *Delete* |
| Error action | *None* or *Delete* | *None*, *Move* (to the error move-to folder) or *Delete* |
| Memory of processed mail | None: without delete, every poll sends everything again | The read flag |

Details that matter:

- IMAP sets `mail.imap(s).peek=true`, so **reading** a mail does not mark it as read. Only a mail that was dispatched gets `SEEN`; a mail whose dispatch failed stays unread and is tried again.
- The actions are strings (`NONE`, `MARK_AS_READ`, `MOVE`, `DELETE`). `getAfterProcessingAction()` and `getErrorAction()` only return what the protocol supports (POP3: `NONE` or `DELETE`), so `EmailPoller` needs no protocol checks of its own.
- A handled mail that is moved gets `SEEN` **before** the move, so it arrives in the move-to folder as read. A failed mail keeps its flags.
- The handler returns a `Result`: `DISPATCHED` (after processing action), `FAILED` (error action) or `SKIPPED` (the channel is stopping: leave it). An exception while reading or dispatching a mail counts as `FAILED`.
- The move-to folders are looked up, and created (and subscribed) when missing, right after the read folder is opened, before any mail is fetched. An empty folder, a folder equal to the read folder, or one that cannot be created fails the poll with a clear `MessagingException`.
- Moving uses IMAP `MOVE` (`IMAPFolder.moveMessages`) when the server advertises it; otherwise `copyMessages` plus the `DELETED` flag, and the read folder is expunged on close. The package-private `useMoveCommand` lets the tests force the fallback.
- Only plain connections and SSL/TLS (`pop3s`, `imaps`) are supported; STARTTLS and OAuth2 are not.

## From mail to message

`EmailPoller.toXml` builds the message:

```xml
<email>
  <subject>…</subject>
  <from>…</from>
  <to>…</to>
  <cc>…</cc>
  <replyTo>…</replyTo>
  <messageId>&lt;…&gt;</messageId>
  <sentDate>Thu Sep 17 08:12:00 CEST 2026</sentDate>
  <sentDateIso>2026-09-17T08:12:00+02:00</sentDateIso>
  <receivedDate>Thu Sep 17 08:12:05 CEST 2026</receivedDate>
  <receivedDateIso>2026-09-17T08:12:05+02:00</receivedDateIso>
  <headers>…</headers>   <!-- only with Include All Headers -->
  <body><![CDATA[…]]></body>
  <htmlBody><![CDATA[…]]></htmlBody>   <!-- only with HTML Body: Include as Well -->
  <attachments>…</attachments>   <!-- only with Attachments: Include -->
</email>
```

- **Addresses** (`from`, `to`, `cc`, `replyTo`) are the bare addresses (`InternetAddress.getAddress()`), comma separated. `replyTo` is empty without a `Reply-To` header (`getReplyTo()` alone would return *From*).
- **Every element is always there**, empty when the mail has no value, except `headers`, which is only written with *Include All Headers*, `htmlBody`, which is only written with *HTML Body: Include as Well*, and `attachments`, which is only written with *Attachments: Include*. With the defaults the XML is exactly that of earlier versions.
- **`sentDate`** in the XML is `Date.toString()`. This format is kept for existing transformers; `receivedDate` uses the same format. `sentDateIso` and `receivedDateIso` are ISO 8601 with the offset of the server's time zone (`Z` for UTC), like the source map.
- **The received date** (`receivedDate()`) is the IMAP internal date. POP3 has none, so then the date of the newest (top) `Received` header that can be parsed; empty when there is none.
- **`headers`** has one `<header name="…">value</header>` per header, in the mail's order, unfolded and with encoded words (`=?UTF-8?Q?…?=`) decoded.
- **`attachments`** (`appendAttachments`) has one `<attachment filename="…" contentType="…" size="…">base64</attachment>` per attachment, in the mail's order, found by `collectAttachments` through all multiparts (not into an attached mail, which is one attachment). `isAttachment` decides: `Content-Disposition: attachment`; or no `Content-Disposition` at all and a file name on a part that is not text, not multipart and has no `Content-ID` (older mailers send files like that; a `Content-ID` means an image the HTML refers to). `filename` is decoded (RFC 2047 and 2231), `contentType` is the base type in lower case, `size` the decoded size in bytes, the content one line of base64 (`FileUtil.decode` in a transformer). `readUpTo` reads through `MimePartDataSource`, like the multiparts, and stops keeping bytes past *Max attachment size*; such an attachment gets `omitted="tooLarge"` and no content, and a warning is logged. No attachments: `<attachments/>`.
- **`htmlBody`** (`extractHtml`) is the original HTML, read with the part's charset: in `multipart/alternative` the last part with HTML (the richest version, also inside a nested `multipart/related`), in other multiparts the first non-attachment part with HTML, attachments skipped. Only characters illegal in XML are removed and `]]>` is split, as in the body; no other cleaning. Empty when the mail has no HTML. `body` is not affected.
- **The body** is plain text (`extractText`):
  - `multipart/alternative`: the `text/plain` part wins; another part (HTML, converted) only when there is no plain text.
  - Other `multipart/*`: the text of all non-attachment parts, joined with a line break.
  - `text/html`: converted with `htmlToText`, a small converter without libraries (drops `script`, `style`, `head` and comments, turns `br`, block ends and list items into line breaks and dashes, decodes common entities).
  - Attachments (`Content-Disposition: attachment`) and non-text parts are skipped (`isAttachment` also counts files without a `Content-Disposition`, but those are never text, so the body is the same).
  - The part's charset is used; UTF-8 when it is missing or unknown.
- **Cleaning** (`cleanText`): line endings to `\n`, non-breaking spaces to spaces, characters illegal in XML 1.0 removed, trailing spaces and more than one blank line removed, trimmed.
- **CDATA safety:** `]]>` in the body is split over two CDATA sections.
- **Subject, from and to** are escaped for XML and cleaned of illegal characters.

**The source map** (`sourceMap`, package-private for the tests) has `subject`, `from`, `to`, `cc`, `replyTo`, `messageId`, `sentDate` and `receivedDate` (ISO 8601 in the server's time zone), `mailbox` (`username@host`) and, for IMAP, `folder`. A missing value is an empty string, so channel scripts need no null checks. When you add a variable, add it to the README's table as well.

## The mail libraries

The engine ships an **old** `jakarta.mail` 1.6.7 / `javax.activation` on its shared classpath. The connector brings its own `jakarta.mail-api` 2.x with Angus Mail, in `lib/`, listed as `SERVER` libraries in `source.xml`.

Two things follow:

- **Parts are read as streams.** `getContent()` would look up content handlers through the activation framework's mailcap, and the engine's older registrations clash with the bundled `jakarta.activation`. So multiparts are parsed with `new MimeMultipart(new MimePartDataSource(part))`, and text with `part.getInputStream()` and the part's charset. Keep it that way when changing the body extraction.
- **The jar names are in `source.xml`.** `assembly.xml` copies the runtime dependencies into `lib/` with their versions in the file name (`angus-mail-2.0.3.jar`), and `source.xml` lists those exact names. **When you change a mail library version in `pom.xml`, update the `library` paths in `source.xml`**, or the engine will not find the classes. Check the zip's `lib/` against `source.xml` after the build.

## Properties and saved channels

Channels are stored with XStream, which **does not run constructors**. A field added in a later version is `null` (objects) or `false`/`0` (primitives) in a channel saved before. `EmailReceiverProperties` is written for that:

- `getMailProtocol()` returns POP3 unless the field says IMAP, so channels saved before IMAP existed (2.0.0) stay POP3.
- `getFolder()` returns `INBOX` when empty.
- `includeHeaders` is a primitive that is `false` in channels saved before it existed, which is also the default: no `<headers>` element, as before.
- `includeHtmlBody` is a primitive as well: `false`, *Convert to text*, no `<htmlBody>` element, for older and new channels.
- `includeAttachments` is a primitive as well: `false`, attachments skipped, for older and new channels. `getMaxAttachmentSize()` returns `10240` (KB) for `null`. A value that is not a whole number of KB fails the poll with a clear message (`getMaxAttachmentBytes()` returns -1); both panels refuse it.
- `unreadOnly` and `markAsRead` are primitives that are `false` in such old channels. That is harmless, because those channels are POP3, where both are ignored.
- `afterProcessingAction` and `errorAction` are `null` in channels saved before the actions existed. `getAfterProcessingAction()` then derives the action from the older `deleteAfterFetch` (*Delete*) and `markAsRead` (*Mark as read*, IMAP), otherwise *None*; `getErrorAction()` returns *None*. `setAfterProcessingAction()` keeps `deleteAfterFetch` and `markAsRead` in step, so a channel still works after a downgrade. The web panel does the same in `normalizeActions()`. `getMoveToFolder()` and `getErrorMoveToFolder()` return `Processed` and `Error` for `null`; `getMoveToFolder()` also for `true`/`false`, which a pre-release build of 3.2 stored when *Move to folder* was a Yes/No setting.

The constructor sets the defaults for **new** channels, including a polling interval of 60 seconds instead of the engine's 5.

### Adding a setting

1. Add the field, its default in the constructor and a null-safe getter to `EmailReceiverProperties`. Choose the getter's fallback so that existing channels behave as before. A new setting that should default to *on* must be a `Boolean` whose getter returns `true` for `null`.
2. Add it to the Swing panel (`EmailReader`: field, `getProperties`, `setProperties`, and `checkProperties` if it is required).
3. Add it to the web panel (`webadmin/web/plugin.js`: `defaults`, a field in the form, and `validate` if it is required).
4. Use it in `EmailPoller` or `EmailReceiver`.
5. Document it in the README's settings table.
6. Test that a channel saved with the previous version still deploys and keeps its behaviour.

## The settings panels

Both panels show the same settings and follow the same rules; there is no shared code, so keep them in sync by hand.

| Rule | Swing (`EmailReader`) | Web (`plugin.js`) |
| --- | --- | --- |
| Folder, Only unread and the move-to folders shown for IMAP only | `updateProtocolFields()` | `visible: isImap` |
| Action choices: IMAP *None/Mark as Read/Move/Delete* and *None/Move/Delete*, POP3 *None/Delete* | `updateProtocolFields()` | `afterProcessingOptions`, `errorOptions` |
| A move-to folder is greyed out unless its action is *Move* (like the File Reader) | `updateActionFields()` | `disabled` |
| Switching to IMAP turns the action *None* into *Mark as read* | `protocolChanged()` | `protocolChanged()` |
| A move-to folder is required for *Move* and must not be the folder that is read | `checkProperties()` | `validate()` |
| A default port (110, 143, 993, 995) follows protocol and SSL; a custom port stays | `protocolOrSslChanged()` | `syncPort()` |
| Host, a port from 1 to 65535 and username required | `checkProperties()` | `validate()` |
| *Include All Headers* as Yes/No radio buttons, default *No* | `includeHeadersYesRadio`/`NoRadio` | `includeHeaders`, `YES_NO` |
| *HTML Body* as Convert to Text/Include as Well radio buttons, default *Convert to Text* | `htmlBodyConvertRadio`/`IncludeRadio` | `includeHtmlBody`, `HTML_BODY_OPTIONS` |
| *Attachments* as Skip/Include radio buttons, default *Skip*; *Max Attachment Size (KB)* greyed out with *Skip*, empty or a whole number | `attachmentsSkipRadio`/`IncludeRadio`, `updateActionFields()`, `checkProperties()` | `includeAttachments`, `ATTACHMENT_OPTIONS`, `disabled`, `validate()` |
| Folder required for IMAP | not checked (an empty folder means `INBOX`) | `validate()` |
| Polling every 60 seconds for a new channel | the properties' constructor | `defaults()` |
| *Test Connection* next to *Host* | `testConnection()`, `getServlet(...)` | `testConnectionButton()`, the host field's `append` |

### Test Connection

Both panels have a *Test Connection* button, built like the File Reader's *Test Read*:

- `EmailConnectorServletInterface` (shared jar, so the Swing client can build its REST proxy) declares `POST /connectors/emailreader/_testConnection` with the channel id and name as query parameters and the `EmailReceiverProperties` as the body. It returns the engine's `ConnectionTestResponse` (`SUCCESS` or `FAILURE` and a message). Permission: *Manage channels*, like the built-in connector tests. `source.xml` registers it with two `apiProvider` entries; the engine adds them to its REST API and the Swing client to its proxies.
- `EmailConnectorServlet` (server jar) calls `EmailPoller.testConnection(properties)`, which checks host and port, connects and logs in with the same JavaMail settings as a poll, and opens the folder that is read **read-only**. It reports the number of mails (IMAP: also unread) and, for IMAP with *Move*, a move-to folder that does not exist yet. It never creates, marks, moves or deletes anything. Errors become a `FAILURE` whose message says what failed: the connection (host, port, SSL), the login or the IMAP folder, with the causes from `EmailPoller.reason()`. Never the password.
- Swing: `EmailReader.testConnection()` uses `getServlet(EmailConnectorServletInterface.class, ...)` with the panel's current properties (`getFilledProperties()`), so the call runs in a worker, and shows the answer with the Administrator's information or warning dialog.
- Web: `plugin.js` appends `connectorTestButton` from `@oie/web-ui` to the host field; it posts the form's properties and shows the answer as a toast. It reads `connectorTestButton` through the module namespace, so a web administrator without it still loads the panel, without the button.

Compiling the servlet needs `javax.ws.rs-api`, `javax.servlet-api`, `swagger-annotations` and, for the Swing dialogs, `swingx-core`, all `provided`: the engine and the Administrator ship them.

**The web panel** is registered with `platform.registerConnectorPanel("Email Reader", "SOURCE", …)`. Engine-hosted web plugins are loaded as a single module, so `plugin.js` may only import the bare `@oie/web-ui` specifier, and it reads React from `platform.React` at render time, not at load time. `defaults()` must produce the same JSON shape as the Java properties (`@class`, `@version`, `pollConnectorProperties`, `sourceConnectorProperties`, and the fields).

## Logging and errors

- Errors of a poll go to the dashboard's error log (an `ErrorEvent` of type `SOURCE_CONNECTOR`) and to `mirth.log`.
- `EmailPoller` logs at INFO how many mails a poll found, and at ERROR a mail that could not be processed. The default `log4j2.properties` hides INFO; the README shows how to switch it on for `com.mirth.connect.connectors.email`.
- Log messages say POP3 or IMAP, the mailbox and the folder, never the password.

## Testing

```bash
cd connector
mvn test
```

All tests are JUnit 5 and run with every `mvn package`, locally and in the build workflow. None needs a real mailbox or network.

| Test | Covers |
| --- | --- |
| `EmailPollerTextTest` | `htmlToText` (script, style, head and comments dropped, line breaks for blocks and list items, table cells, entities) and `cleanText` (line endings, non-breaking spaces, characters illegal in XML, trailing spaces, blank lines). |
| `EmailPollerXmlTest` | `toXml` for plain, HTML-only, `multipart/alternative` (plain wins, HTML as fallback) and `multipart/mixed` mail (attachments skipped); the new elements (`cc`, `replyTo`, `messageId`, ISO dates, the received date from the `Received` header or the IMAP internal date, empty when missing) and the optional `headers` element; charsets (ISO-8859-1, windows-1252, quoted-printable, base64, missing and unknown charset as UTF-8); escaping of the headers, `]]>` in the body and characters illegal in XML. Mails are parsed from text with `MimeMessage`. |
| `EmailPollerAttachmentTest` | `toXml` with *Attachments: Include*: a PDF that decodes to its original (binary) bytes, *Skip* giving exactly the earlier XML, `<attachments/>` without attachments, inline parts (`Content-ID`, `Content-Disposition: inline`) skipped and a file without `Content-Disposition` included, the maximum size (just over and exactly at it), encoded and escaped file names, an attached mail. |
| `EmailPollerSourceMapTest` | The source map: all variables for IMAP, the time zone of `sentDate`, `cc`, `replyTo` and `receivedDate`, and empty values for missing headers with POP3. |
| `EmailPollerHtmlBodyTest` | `toXml` with *HTML Body: Include as Well*: the HTML table of a `multipart/alternative` mail in `htmlBody` next to the text `body`, *Convert to Text* giving exactly the earlier XML, an HTML-only mail in another charset, an empty `htmlBody` for plain text, HTML inside `multipart/related`, an attached HTML file skipped, `]]>` and illegal characters. |
| `EmailPollerGreenMailTest` | `EmailPoller.poll` against an embedded mail server ([GreenMail](https://greenmail-mail-test.github.io/greenmail/)) on free ports. POP3: fetch, the same mails again with *None*, *Delete*, a refused dispatch that stays on the server, *Only unread*/*Mark as read* ignored, the error action *Delete*, *Move* ignored, a wrong password. IMAP: fetch without setting the read flag (peek), *Only unread*, *Mark as read*, a refused dispatch and a failing handler that leave the mail unread, *Delete* of dispatched mail only, another folder, a missing folder. *Move* with `MOVE` and with copy and delete, into a new and an existing folder, as read; the error action *Move* for refused mail, for a failing handler and together with *Move*; the error action *Delete*; a skipped mail that stays; an empty move-to folder and one equal to the read folder; an older channel with *Delete after fetch*. Attachments: included over IMAP, left out over POP3 when too large, skipped by default, an invalid maximum failing the poll. |
| `EmailPollerGreenMailTest` (Test Connection) | `EmailPoller.testConnection` against GreenMail: POP3 and IMAP counts (IMAP unread), nothing changed on the server and a missing move-to folder reported but not created; a missing IMAP folder, a wrong password (POP3 and IMAP), a port without a server, an empty host and an invalid port; `reason()` following the causes. |
| `EmailReceiverPropertiesTest` | The actions: defaults, channels saved before the actions existed (IMAP and POP3), POP3 only deleting, and the older settings kept in step. The attachment settings' defaults and the maximum size in KB. |

`toXml`, `htmlToText`, `cleanText` and `sourceMap` are package-private and static so the tests can call them without a server. GreenMail brings its own mail implementation; it is excluded in `pom.xml`, so the tests run against the `angus-mail` the connector ships. SSL/TLS connections are not covered: test those by hand (below).

## Trying it in OIE

1. `mvn clean package` in `connector/`.
2. Install `connector/target/email-reader-connector-<version>.zip` on a **test** server (*Settings > Extensions > Install Extension*) and restart the service. Restart the Swing Administrator; in the web administrator, refresh with Ctrl+F5.
3. Use a **test mailbox**, never a real one: with POP3 and the action *None*, every poll sends every mail again; with *Delete*, mails are deleted.
4. Send test mails: plain text, HTML only, `multipart/alternative`, one with an attachment, one with umlauts in another charset.
5. Check the XML and the source map (*Mappings → Source Map*) in the message browser, the read flags or deletions in the mailbox, and the dashboard's error log for a wrong password or host.

## GitHub workflows

| Workflow | Does |
| --- | --- |
| `build.yml` | On every push to `main`, every pull request and every version tag: builds and tests on OIE 4.6.0 with Java 17, and on 4.7.0 with Java 17 and 21. The engine jars come from the engine's GitHub release (`download-oie.sh`, `install-oie-jars.sh`) and are cached with the Maven repository. These builds are never signed. The 4.6.0 build runs `check-versions.sh` and keeps the unsigned zip as an artifact (`email-reader-unsigned`); a failed build keeps the test reports. On a tag `v<version>`, after all builds pass, the `sign` job builds and signs the release zip in the `release` environment (see *Signing*), and the `release` job creates the release with that zip and its SHA-256 (`release.sh`), then calls `catalog-pr.yml`. The workflow token is read-only; only the `release` job has `contents: write`. |
| `catalog-pr.yml` | On a published release, files a pull request to the [OIE Community Store catalog](https://github.com/gibson9583/oie-community-catalog) from the fork `<owner>/oie-community-catalog`, using `oie.json` at the tag. Needs the secret `CATALOG_TOKEN` (a classic PAT with `public_repo`); skipped without it. |
| `jira-issue.yml` | Creates a Jira issue for every new GitHub issue and comments its key. Needs the variables `JIRA_BASE_URL`, `JIRA_EMAIL`, `JIRA_PROJECT_KEY` and the secret `JIRA_API_TOKEN`. |

`main` is protected against force pushes and deletion (ruleset *Protect main*).

## Releasing

1. **Branch and pull request.** Reference the issue (`Closes #n`).
2. **Version.** Set the new version in all four places; `check-versions.sh` (run by the build workflow) fails when they differ:
   - `connector/pom.xml` (`<version>`)
   - `connector/src/main/resources/source.xml` (`<pluginVersion>`)
   - `oie.json` (`"version"`)
   - `connector/webadmin/plugin.json` (`"version"`)
3. **Engine versions.** `<mirthVersion>` in `source.xml` lists every OIE version the extension may load on (now `4.6.0,4.7.0`). OIE only loads an extension whose list contains its **exact** version, so a new OIE release needs a new connector release.
4. **Build and test** with `mvn clean package`, and try the zip in OIE. The pull request's build must be green.
5. **Merge** the pull request.
6. **Release.** Push a tag `v<version>` on the merge commit: `build.yml` builds, tests and signs it, creates the release with the zip and its SHA-256, and files the catalog pull request. Edit the generated release notes afterwards. Or create the release by hand, with the zip and its checksum; a release that already has the zip is left as it is when the tag build runs:

   ```bash
   cd connector/target
   sha256sum email-reader-connector-3.1.2.zip > email-reader-connector-3.1.2.zip.sha256
   gh release create v3.1.2 email-reader-connector-3.1.2.zip email-reader-connector-3.1.2.zip.sha256 \
     --target main --title "3.1.2: …" --notes-file notes.md
   ```

   Release notes say what changed for the user, how to upgrade (install over the old version within 3.x and restart; channel settings are kept), and the SHA-256.
7. **Catalog.** Publishing the release runs `catalog-pr.yml` (a release made by the tag build calls it directly). Check its pull request, and close earlier ones of this connector that are still open.
8. **Jira.** Closing a GitHub issue does not close its Jira issue: set it to *Done* yourself.
9. **Documentation.** Update the README when settings, the XML or the source map change.

## Conventions

- Every source file starts with the MPL 2.0 header.
- Java 11 language level. Runtime dependencies go into `lib/` and into `source.xml`; anything the engine already ships is `provided`.
- Never rename the connector, its classes or its package: saved channels depend on them.
- A mail leaves the server (deleted or marked) only after a successful dispatch.
- Transformation logic belongs in the channel, not in the connector: the XML stays small and simple.
- Error and log messages name the protocol, mailbox and folder, never the password.
- Comments explain *why*; keep them short.
