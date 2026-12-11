// Email Reader source connector (POP3 and IMAP) - settings panel for the web administrator.
// Engine-hosted plugins are loaded as a single blob module, so only bare @oie/*
// imports (resolved through the page's import map) are available. The form
// building blocks come from @oie/web-ui; React comes from the platform object.
import {
  ConnectorForm,
  PollSection,
  YES_NO,
  asBool,
  requireFields,
  defaultSourceProperties,
  defaultPollProperties
} from "@oie/web-ui";
// Read through the namespace so a web administrator without it still loads the panel (no button then).
import * as webUi from "@oie/web-ui";

const PROPERTIES_CLASS = "com.mirth.connect.connectors.email.shared.EmailReceiverProperties";
const CONNECTOR_NAME = "Email Reader";

const isImap = (p) => p.mailProtocol === "IMAP";

// Test Connection, like the File Reader's Test Read: EmailConnectorServlet connects and logs in with the
// settings as they are in the form and opens the folder that is read. The answer is shown as a toast.
const TEST_CONNECTION_PATH = "/connectors/emailreader/_testConnection";
function testConnectionButton(channel, properties) {
  if (typeof webUi.connectorTestButton !== "function") {
    return null;
  }
  return webUi.connectorTestButton({ label: "Test Connection", icon: "mail", path: TEST_CONNECTION_PATH, channel, properties });
}
const sameFolder = (a, b) => String(a ?? "").trim().toLowerCase() === String(b ?? "").trim().toLowerCase();

// 995/110 (POP3) and 993/143 (IMAP) follow the protocol and SSL choice; a custom port is left alone.
const DEFAULT_PORTS = { POP3: { true: "995", false: "110" }, IMAP: { true: "993", false: "143" } };
const isDefaultPort = (port) => ["110", "143", "993", "995"].includes(String(port ?? "").trim());
function syncPort(properties) {
  if (isDefaultPort(properties.port)) {
    properties.port = DEFAULT_PORTS[isImap(properties) ? "IMAP" : "POP3"][String(asBool(properties.useSsl))];
  }
}

// After processing and error actions, like the File Reader. Mark as Read and Move are IMAP only
// (EmailReceiverProperties.getAfterProcessingAction / getErrorAction do the same).
const NONE = { value: "NONE", label: "None" };
const MARK_AS_READ = { value: "MARK_AS_READ", label: "Mark as Read" };
const MOVE = { value: "MOVE", label: "Move" };
const DELETE = { value: "DELETE", label: "Delete" };
const afterProcessingOptions = (p) => (isImap(p) ? [NONE, MARK_AS_READ, MOVE, DELETE] : [NONE, DELETE]);
const errorOptions = (p) => (isImap(p) ? [NONE, MOVE, DELETE] : [NONE, DELETE]);
const isMove = (p) => isImap(p) && p.afterProcessingAction === "MOVE";
const HTML_BODY_OPTIONS = [
  { value: false, label: "Convert to Text" },
  { value: true, label: "Include as Well" }
];
const ATTACHMENT_OPTIONS = [
  { value: false, label: "Skip" },
  { value: true, label: "Include" }
];
const isErrorMove = (p) => isImap(p) && p.errorAction === "MOVE";

// A channel saved before the actions existed has Delete After Fetch and Mark as Read instead.
function afterProcessingAction(p) {
  const action = p.afterProcessingAction || (asBool(p.deleteAfterFetch) ? "DELETE" : asBool(p.markAsRead) ? "MARK_AS_READ" : "NONE");
  return afterProcessingOptions(p).some((o) => o.value === action) ? action : "NONE";
}
function normalizeActions(p) {
  p.afterProcessingAction = afterProcessingAction(p);
  p.errorAction = errorOptions(p).some((o) => o.value === p.errorAction) ? p.errorAction : "NONE";
  // Missing in older channels; a Yes/No value in channels saved with a pre-release build of 3.2.
  if (p.moveToFolder == null || typeof p.moveToFolder === "boolean" || p.moveToFolder === "true" || p.moveToFolder === "false") {
    p.moveToFolder = "Processed";
  }
  if (p.errorMoveToFolder == null) {
    p.errorMoveToFolder = "Error";
  }
  // The older settings stay in step, so a downgrade behaves alike.
  p.deleteAfterFetch = p.afterProcessingAction === "DELETE";
  p.markAsRead = p.afterProcessingAction === "MARK_AS_READ" || p.afterProcessingAction === "MOVE";
}
function protocolChanged(p) {
  syncPort(p);
  // A new IMAP channel should not fetch the same mail on every poll.
  if (isImap(p) && p.afterProcessingAction === "NONE") {
    p.afterProcessingAction = "MARK_AS_READ";
  }
  normalizeActions(p);
}

export function createEmailReader(platform) {
  return {
    defaults(version) {
      return {
        "@class": PROPERTIES_CLASS,
        "@version": version,
        pluginProperties: null,
        // The engine default of 5 seconds is far too eager for a mailbox.
        pollConnectorProperties: { ...defaultPollProperties(version), pollingFrequency: 60000 },
        sourceConnectorProperties: defaultSourceProperties(version),
        mailProtocol: "POP3",
        host: "",
        port: "995",
        useSsl: true,
        username: "",
        password: "",
        deleteAfterFetch: false,
        folder: "INBOX",
        unreadOnly: true,
        markAsRead: true,
        afterProcessingAction: "MARK_AS_READ",
        moveToFolder: "Processed",
        errorAction: "NONE",
        errorMoveToFolder: "Error",
        includeHeaders: false,
        includeHtmlBody: false,
        includeAttachments: false,
        maxAttachmentSize: "10240"
      };
    },

    component({ properties, channel, onChange }) {
      // platform.React is set by the shell at boot, so read it at render time.
      const React = platform.React;
      // Older channels get their action from Delete After Fetch and Mark as Read; POP3 can only delete.
      normalizeActions(properties);
      // Missing in channels saved before 3.2.
      if (properties.includeHeaders == null) {
        properties.includeHeaders = false;
      }
      if (properties.includeHtmlBody == null) {
        properties.includeHtmlBody = false;
      }
      if (properties.includeAttachments == null) {
        properties.includeAttachments = false;
      }
      if (properties.maxAttachmentSize == null) {
        properties.maxAttachmentSize = "10240";
      }
      return React.createElement(
        "div",
        null,
        React.createElement(PollSection, { properties, onChange }),
        React.createElement(ConnectorForm, {
          properties,
          onChange,
          fields: [
            { section: "Mail Server Settings" },
            {
              key: "mailProtocol",
              label: "Protocol",
              type: "select",
              width: "110px",
              options: ["POP3", "IMAP"],
              refresh: true,
              onSet: protocolChanged,
              tooltip: "POP3 downloads what is in the mailbox. IMAP can read one folder and keep track of read mails."
            },
            {
              key: "host",
              label: "Host",
              type: "text",
              width: "220px",
              tooltip: "Host name of the mail server, e.g. pop.provider.com or imap.provider.com",
              append: () => testConnectionButton(channel, properties)
            },
            { key: "port", label: "Port", type: "number", width: "90px", tooltip: "POP3: 995 (SSL) or 110. IMAP: 993 (SSL) or 143." },
            { key: "useSsl", label: "Use SSL", type: "radio", options: YES_NO, onSet: syncPort, tooltip: "POP3S / IMAPS (encrypted connection)" },
            { key: "username", label: "Username", type: "text", width: "220px" },
            { key: "password", label: "Password", type: "password", width: "220px" },
            { key: "folder", label: "Folder", type: "text", width: "220px", visible: isImap, tooltip: "IMAP folder to read, e.g. INBOX" },
            {
              key: "unreadOnly",
              label: "Only Unread",
              type: "radio",
              options: YES_NO,
              visible: isImap,
              tooltip: "Fetch only mails that are not marked as read. With No, every poll dispatches every mail in the folder again (unless they are deleted)."
            },
            {
              key: "includeHeaders",
              label: "Include All Headers",
              type: "radio",
              options: YES_NO,
              tooltip: "Also put every header of the mail (Received, X- headers, ...) in a <headers> element of the message."
            },
            {
              key: "includeHtmlBody",
              label: "HTML Body",
              type: "radio",
              options: HTML_BODY_OPTIONS,
              tooltip: "Convert to Text: only the plain-text <body> (the text part, or the HTML converted to text). Include as Well: also the original HTML in an <htmlBody> element, so tables and links keep their structure."
            },
            {
              key: "includeAttachments",
              label: "Attachments",
              type: "radio",
              options: ATTACHMENT_OPTIONS,
              refresh: true,
              tooltip: "Skip: only the text of the mail is in the message. Include: also every attachment, base64 encoded, in an <attachments> element; decode one in a transformer with FileUtil.decode()."
            },
            {
              key: "maxAttachmentSize",
              label: "Max Attachment Size (KB)",
              type: "number",
              width: "90px",
              disabled: (p) => !asBool(p.includeAttachments),
              tooltip: "A larger attachment is listed without its content, so a huge file does not end up in the message database. 0 is no limit."
            },
            { section: "After Processing" },
            {
              key: "afterProcessingAction",
              label: "After Processing Action",
              type: "radio",
              options: afterProcessingOptions,
              refresh: true,
              onSet: normalizeActions,
              tooltip: "What happens to a mail once it was handed to the channel. None: it stays as it is. Mark as Read (IMAP): together with Only Unread every mail is fetched once. Move (IMAP): to the move-to folder, as read. Delete: removed from the server."
            },
            {
              key: "moveToFolder",
              label: "Move-to Folder",
              type: "text",
              width: "220px",
              visible: isImap,
              disabled: (p) => !isMove(p),
              tooltip: "IMAP folder handled mail is moved to, e.g. Processed or INBOX/Processed. Created when it does not exist."
            },
            {
              key: "errorAction",
              label: "Error Action",
              type: "radio",
              options: errorOptions,
              refresh: true,
              onSet: normalizeActions,
              tooltip: "What happens to a mail that could not be read or handed to the channel. None: it stays and is tried again on the next poll. Move (IMAP): to the error move-to folder. Delete: removed from the server (the mail is lost)."
            },
            {
              key: "errorMoveToFolder",
              label: "Error Move-to Folder",
              type: "text",
              width: "220px",
              visible: isImap,
              disabled: (p) => !isErrorMove(p),
              tooltip: "IMAP folder failed mail is moved to, e.g. Error. Created when it does not exist."
            }
          ]
        })
      );
    },

    // Mirrors the Swing panel (EmailReader.checkProperties).
    validate(properties) {
      const errors = requireFields(properties, [
        { key: "host", label: "Host" },
        { key: "port", label: "Port" },
        { key: "username", label: "Username" },
        { key: "folder", label: "Folder", when: isImap },
        { key: "moveToFolder", label: "Move-to Folder", when: isMove },
        { key: "errorMoveToFolder", label: "Error Move-to Folder", when: isErrorMove }
      ]);
      // Moving mail to the folder that is being read would dispatch it again on every poll.
      if (isMove(properties) && !errors.some((e) => e.key === "moveToFolder") && sameFolder(properties.moveToFolder, properties.folder)) {
        errors.push({ key: "moveToFolder", label: "Move-to Folder (not the folder that is read)" });
      }
      if (isErrorMove(properties) && !errors.some((e) => e.key === "errorMoveToFolder") && sameFolder(properties.errorMoveToFolder, properties.folder)) {
        errors.push({ key: "errorMoveToFolder", label: "Error Move-to Folder (not the folder that is read)" });
      }
      const port = Number(String(properties.port ?? "").trim());
      if (!errors.some((e) => e.key === "port") && !(Number.isInteger(port) && port >= 1 && port <= 65535)) {
        errors.push({ key: "port", label: "Port (1-65535)" });
      }
      // Empty or 0 is no limit, like EmailReceiverProperties.isValidMaxAttachmentSize.
      const maxAttachmentSize = String(properties.maxAttachmentSize ?? "").trim();
      if (asBool(properties.includeAttachments) && maxAttachmentSize !== "" && !/^\d+$/.test(maxAttachmentSize)) {
        errors.push({ key: "maxAttachmentSize", label: "Max Attachment Size (KB, 0 is no limit)" });
      }
      return errors;
    }
  };
}

export function register(platform) {
  platform.registerConnectorPanel(CONNECTOR_NAME, "SOURCE", createEmailReader(platform));
}
