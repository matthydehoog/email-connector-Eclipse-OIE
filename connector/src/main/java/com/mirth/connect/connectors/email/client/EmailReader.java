/*
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
 * If a copy of the MPL was not distributed with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 */

package com.mirth.connect.connectors.email.client;

import javax.swing.ButtonGroup;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;

import net.miginfocom.swing.MigLayout;

import com.mirth.connect.client.core.ClientException;
import com.mirth.connect.client.ui.PlatformUI;
import com.mirth.connect.client.ui.UIConstants;
import com.mirth.connect.client.ui.components.MirthCheckBox;
import com.mirth.connect.client.ui.components.MirthComboBox;
import com.mirth.connect.client.ui.components.MirthPasswordField;
import com.mirth.connect.client.ui.components.MirthRadioButton;
import com.mirth.connect.client.ui.components.MirthTextField;
import com.mirth.connect.client.ui.panels.connectors.ConnectorSettingsPanel;
import com.mirth.connect.client.ui.panels.connectors.ResponseHandler;
import com.mirth.connect.connectors.email.shared.EmailConnectorServletInterface;
import com.mirth.connect.connectors.email.shared.EmailReceiverProperties;
import com.mirth.connect.donkey.model.channel.ConnectorProperties;
import com.mirth.connect.util.ConnectionTestResponse;

/** Swing settings panel of the "Email Reader" source connector (POP3 and IMAP). */
public class EmailReader extends ConnectorSettingsPanel {

    public EmailReader() {
        initComponents();
        initLayout();
        updateProtocolFields();
    }

    @Override
    public String getConnectorName() {
        return new EmailReceiverProperties().getName();
    }

    @Override
    public ConnectorProperties getProperties() {
        EmailReceiverProperties properties = new EmailReceiverProperties();

        properties.setMailProtocol(isImapSelected() ? EmailReceiverProperties.MAIL_IMAP : EmailReceiverProperties.MAIL_POP3);
        properties.setHost(hostField.getText().trim());
        properties.setPort(portField.getText().trim());
        properties.setUseSsl(sslCheckBox.isSelected());
        properties.setUsername(usernameField.getText().trim());
        properties.setPassword(new String(passwordField.getPassword()));
        properties.setFolder(folderField.getText().trim());
        properties.setUnreadOnly(unreadCheckBox.isSelected());
        properties.setAfterProcessingAction(selectedAfterProcessingAction());
        properties.setMoveToFolder(moveToFolderField.getText().trim());
        properties.setErrorAction(selectedErrorAction());
        properties.setErrorMoveToFolder(errorMoveToFolderField.getText().trim());
        properties.setIncludeHeaders(includeHeadersYesRadio.isSelected());
        properties.setIncludeHtmlBody(htmlBodyIncludeRadio.isSelected());
        properties.setIncludeAttachments(attachmentsIncludeRadio.isSelected());
        properties.setMaxAttachmentSize(maxAttachmentSizeField.getText().trim());

        return properties;
    }

    @Override
    public void setProperties(ConnectorProperties properties) {
        EmailReceiverProperties props = (EmailReceiverProperties) properties;

        // The listeners must not rewrite the port while the saved values are being loaded.
        loading = true;
        try {
            protocolComboBox.setSelectedItem(props.getMailProtocol());
            hostField.setText(props.getHost());
            portField.setText(props.getPort());
            sslCheckBox.setSelected(props.isUseSsl());
            usernameField.setText(props.getUsername());
            passwordField.setText(props.getPassword());
            folderField.setText(props.getFolder());
            unreadCheckBox.setSelected(props.isUnreadOnly());
            selectAfterProcessingAction(props.getAfterProcessingAction());
            moveToFolderField.setText(props.getMoveToFolder());
            selectErrorAction(props.getErrorAction());
            errorMoveToFolderField.setText(props.getErrorMoveToFolder());
            if (props.isIncludeHeaders()) {
                includeHeadersYesRadio.setSelected(true);
            } else {
                includeHeadersNoRadio.setSelected(true);
            }
            if (props.isIncludeHtmlBody()) {
                htmlBodyIncludeRadio.setSelected(true);
            } else {
                htmlBodyConvertRadio.setSelected(true);
            }
            if (props.isIncludeAttachments()) {
                attachmentsIncludeRadio.setSelected(true);
            } else {
                attachmentsSkipRadio.setSelected(true);
            }
            maxAttachmentSizeField.setText(props.getMaxAttachmentSize());
        } finally {
            loading = false;
        }
        updateProtocolFields();
    }

    @Override
    public ConnectorProperties getDefaults() {
        return new EmailReceiverProperties();
    }

    @Override
    public boolean checkProperties(ConnectorProperties properties, boolean highlight) {
        EmailReceiverProperties props = (EmailReceiverProperties) properties;

        boolean valid = true;

        if (props.getHost().isEmpty()) {
            valid = false;
            if (highlight) {
                hostField.setBackground(UIConstants.INVALID_COLOR);
            }
        }

        if (!isValidPort(props.getPort())) {
            valid = false;
            if (highlight) {
                portField.setBackground(UIConstants.INVALID_COLOR);
            }
        }

        if (props.getUsername().isEmpty()) {
            valid = false;
            if (highlight) {
                usernameField.setBackground(UIConstants.INVALID_COLOR);
            }
        }

        if (props.isImap() && folderField.getText().trim().isEmpty()) {
            valid = false;
            if (highlight) {
                folderField.setBackground(UIConstants.INVALID_COLOR);
            }
        }

        // Moving mail to the folder that is being read would dispatch it again on every poll.
        String folder = folderField.getText().trim();
        if (EmailReceiverProperties.ACTION_MOVE.equals(props.getAfterProcessingAction())
                && !isValidMoveToFolder(moveToFolderField.getText(), folder)) {
            valid = false;
            if (highlight) {
                moveToFolderField.setBackground(UIConstants.INVALID_COLOR);
            }
        }

        if (EmailReceiverProperties.ACTION_MOVE.equals(props.getErrorAction())
                && !isValidMoveToFolder(errorMoveToFolderField.getText(), folder)) {
            valid = false;
            if (highlight) {
                errorMoveToFolderField.setBackground(UIConstants.INVALID_COLOR);
            }
        }

        if (props.isIncludeAttachments() && !EmailReceiverProperties.isValidMaxAttachmentSize(props.getMaxAttachmentSize())) {
            valid = false;
            if (highlight) {
                maxAttachmentSizeField.setBackground(UIConstants.INVALID_COLOR);
            }
        }

        return valid;
    }

    @Override
    public void resetInvalidProperties() {
        hostField.setBackground(null);
        portField.setBackground(null);
        usernameField.setBackground(null);
        folderField.setBackground(null);
        moveToFolderField.setBackground(null);
        errorMoveToFolderField.setBackground(null);
        maxAttachmentSizeField.setBackground(null);
    }

    /**
     * Like the File Reader's Test Read: the engine connects and logs in with the settings as they are in
     * the panel (not yet saved) and opens the folder that is read; the answer is shown in a dialog.
     */
    private void testConnection() {
        ResponseHandler handler = new ResponseHandler() {
            @Override
            public void handle(Object response) {
                ConnectionTestResponse result = (ConnectionTestResponse) response;
                if (result == null) {
                    PlatformUI.MIRTH_FRAME.alertError(EmailReader.this, "Failed to invoke service.");
                } else if (ConnectionTestResponse.Type.SUCCESS.equals(result.getType())) {
                    PlatformUI.MIRTH_FRAME.alertInformation(EmailReader.this, result.getMessage());
                } else {
                    PlatformUI.MIRTH_FRAME.alertWarning(EmailReader.this, result.getMessage());
                }
            }
        };

        try {
            getServlet(EmailConnectorServletInterface.class, "Testing connection...", "Failed to invoke service: ", handler)
                    .testConnection(getChannelId(), getChannelName(), (EmailReceiverProperties) getFilledProperties());
        } catch (ClientException e) {
            // Not thrown: getServlet runs the call in a worker and reports errors itself.
        }
    }

    private static boolean isValidMoveToFolder(String moveToFolder, String folder) {
        String name = moveToFolder.trim();
        return !name.isEmpty() && !name.equalsIgnoreCase(folder);
    }

    private String selectedAfterProcessingAction() {
        if (afterMarkReadRadio.isSelected()) {
            return EmailReceiverProperties.ACTION_MARK_AS_READ;
        } else if (afterMoveRadio.isSelected()) {
            return EmailReceiverProperties.ACTION_MOVE;
        } else if (afterDeleteRadio.isSelected()) {
            return EmailReceiverProperties.ACTION_DELETE;
        }
        return EmailReceiverProperties.ACTION_NONE;
    }

    private void selectAfterProcessingAction(String action) {
        if (EmailReceiverProperties.ACTION_MARK_AS_READ.equals(action)) {
            afterMarkReadRadio.setSelected(true);
        } else if (EmailReceiverProperties.ACTION_MOVE.equals(action)) {
            afterMoveRadio.setSelected(true);
        } else if (EmailReceiverProperties.ACTION_DELETE.equals(action)) {
            afterDeleteRadio.setSelected(true);
        } else {
            afterNoneRadio.setSelected(true);
        }
    }

    private String selectedErrorAction() {
        if (errorMoveRadio.isSelected()) {
            return EmailReceiverProperties.ACTION_MOVE;
        } else if (errorDeleteRadio.isSelected()) {
            return EmailReceiverProperties.ACTION_DELETE;
        }
        return EmailReceiverProperties.ACTION_NONE;
    }

    private void selectErrorAction(String action) {
        if (EmailReceiverProperties.ACTION_MOVE.equals(action)) {
            errorMoveRadio.setSelected(true);
        } else if (EmailReceiverProperties.ACTION_DELETE.equals(action)) {
            errorDeleteRadio.setSelected(true);
        } else {
            errorNoneRadio.setSelected(true);
        }
    }

    private static boolean isValidPort(String value) {
        try {
            int port = Integer.parseInt(value.trim());
            return port >= 1 && port <= 65535;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private boolean isImapSelected() {
        return EmailReceiverProperties.MAIL_IMAP.equals(protocolComboBox.getSelectedItem());
    }

    /**
     * Shows the IMAP-only fields and actions for IMAP (POP3 can only delete) and, like the File Reader,
     * enables a move-to folder only when its action is Move.
     */
    private void updateProtocolFields() {
        boolean imap = isImapSelected();
        if (!imap && (afterMarkReadRadio.isSelected() || afterMoveRadio.isSelected())) {
            afterNoneRadio.setSelected(true);
        }
        if (!imap && errorMoveRadio.isSelected()) {
            errorNoneRadio.setSelected(true);
        }
        folderLabel.setVisible(imap);
        folderField.setVisible(imap);
        unreadLabel.setVisible(imap);
        unreadCheckBox.setVisible(imap);
        afterMarkReadRadio.setVisible(imap);
        afterMoveRadio.setVisible(imap);
        moveToFolderLabel.setVisible(imap);
        moveToFolderField.setVisible(imap);
        errorMoveRadio.setVisible(imap);
        errorMoveToFolderLabel.setVisible(imap);
        errorMoveToFolderField.setVisible(imap);
        updateActionFields();
        revalidate();
        repaint();
    }

    private void updateActionFields() {
        boolean move = afterMoveRadio.isSelected();
        moveToFolderLabel.setEnabled(move);
        moveToFolderField.setEnabled(move);
        boolean errorMove = errorMoveRadio.isSelected();
        errorMoveToFolderLabel.setEnabled(errorMove);
        errorMoveToFolderField.setEnabled(errorMove);
        boolean includeAttachments = attachmentsIncludeRadio.isSelected();
        maxAttachmentSizeLabel.setEnabled(includeAttachments);
        maxAttachmentSizeField.setEnabled(includeAttachments);
    }

    /** A new IMAP channel should not fetch the same mail on every poll: switching to IMAP turns None into Mark as read. */
    private void protocolChanged() {
        if (!loading && isImapSelected() && afterNoneRadio.isSelected()) {
            afterMarkReadRadio.setSelected(true);
        }
        protocolOrSslChanged();
    }

    /** A default port (110/143/993/995) follows the protocol and SSL choice; a custom port is left alone. */
    private void protocolOrSslChanged() {
        if (!loading && EmailReceiverProperties.isDefaultPort(portField.getText().trim())) {
            String mailProtocol = isImapSelected() ? EmailReceiverProperties.MAIL_IMAP : EmailReceiverProperties.MAIL_POP3;
            portField.setText(EmailReceiverProperties.defaultPort(mailProtocol, sslCheckBox.isSelected()));
        }
        updateProtocolFields();
    }

    private void initComponents() {
        setBackground(UIConstants.BACKGROUND_COLOR);

        protocolLabel = new JLabel("Protocol:");
        protocolComboBox = new MirthComboBox<String>();
        protocolComboBox.setModel(new DefaultComboBoxModel<String>(new String[] { EmailReceiverProperties.MAIL_POP3, EmailReceiverProperties.MAIL_IMAP }));
        protocolComboBox.setToolTipText("POP3 downloads what is in the mailbox. IMAP can read one folder and keep track of read mails.");
        protocolComboBox.addActionListener(evt -> protocolChanged());

        hostLabel = new JLabel("Host:");
        hostField = new MirthTextField();
        hostField.setToolTipText("Host name of the mail server, e.g. pop.provider.com or imap.provider.com");

        testConnectionButton = new JButton("Test Connection");
        testConnectionButton.setToolTipText("Connect and log in to the mail server with these settings and open the folder that is read. Nothing on the server is changed.");
        testConnectionButton.addActionListener(evt -> testConnection());

        portLabel = new JLabel("Port:");
        portField = new MirthTextField();
        portField.setToolTipText("POP3: 995 (SSL) or 110. IMAP: 993 (SSL) or 143.");

        sslLabel = new JLabel("Use SSL:");
        sslCheckBox = new MirthCheckBox("Encrypted connection (POP3S / IMAPS)");
        sslCheckBox.setBackground(UIConstants.BACKGROUND_COLOR);
        sslCheckBox.addActionListener(evt -> protocolOrSslChanged());

        usernameLabel = new JLabel("Username:");
        usernameField = new MirthTextField();

        passwordLabel = new JLabel("Password:");
        passwordField = new MirthPasswordField();

        folderLabel = new JLabel("Folder:");
        folderField = new MirthTextField();
        folderField.setToolTipText("IMAP folder to read, e.g. INBOX");

        unreadLabel = new JLabel("Only unread:");
        unreadCheckBox = new MirthCheckBox("Fetch only mails that are not marked as read");
        unreadCheckBox.setBackground(UIConstants.BACKGROUND_COLOR);
        unreadCheckBox.setToolTipText("With this off, every poll dispatches every mail in the folder again (unless they are deleted)");

        afterProcessingLabel = new JLabel("After Processing Action:");
        afterNoneRadio = radio("None", "Leave the mail as it is. With Only unread off, every poll dispatches it again.");
        afterMarkReadRadio = radio("Mark as Read", "IMAP: mark the mail as read once it was handed to the channel. Together with Only unread every mail is fetched once.");
        afterMoveRadio = radio("Move", "IMAP: move the mail to the move-to folder (as read) once it was handed to the channel, so the folder that is read only shows what is still to be done.");
        afterDeleteRadio = radio("Delete", "Delete the mail from the server once it was handed to the channel.");
        ButtonGroup afterGroup = new ButtonGroup();
        afterProcessingPanel = radioPanel(afterGroup, afterNoneRadio, afterMarkReadRadio, afterMoveRadio, afterDeleteRadio);

        moveToFolderLabel = new JLabel("Move-to Folder:");
        moveToFolderField = new MirthTextField();
        moveToFolderField.setToolTipText("IMAP folder handled mail is moved to, e.g. Processed or INBOX/Processed. Created when it does not exist.");

        errorActionLabel = new JLabel("Error Action:");
        errorNoneRadio = radio("None", "Leave a mail that could not be read or handed to the channel where it is; it is tried again on the next poll.");
        errorMoveRadio = radio("Move", "IMAP: move a mail that could not be read or handed to the channel to the error move-to folder.");
        errorDeleteRadio = radio("Delete", "Delete a mail that could not be read or handed to the channel. The mail is lost.");
        ButtonGroup errorGroup = new ButtonGroup();
        errorActionPanel = radioPanel(errorGroup, errorNoneRadio, errorMoveRadio, errorDeleteRadio);

        errorMoveToFolderLabel = new JLabel("Error Move-to Folder:");
        errorMoveToFolderField = new MirthTextField();
        errorMoveToFolderField.setToolTipText("IMAP folder failed mail is moved to, e.g. Error. Created when it does not exist.");

        includeHeadersLabel = new JLabel("Include All Headers:");
        String includeHeadersToolTip = "Also put every header of the mail (Received, X- headers, ...) in a <headers> element of the message.";
        includeHeadersYesRadio = radio("Yes", includeHeadersToolTip);
        includeHeadersNoRadio = radio("No", includeHeadersToolTip);
        includeHeadersNoRadio.setSelected(true);
        ButtonGroup includeHeadersGroup = new ButtonGroup();
        includeHeadersPanel = radioPanel(includeHeadersGroup, includeHeadersYesRadio, includeHeadersNoRadio);

        htmlBodyLabel = new JLabel("HTML Body:");
        htmlBodyConvertRadio = radio("Convert to Text", "Only the plain-text <body>: the text part of the mail, or its HTML converted to text when it has no text part.");
        htmlBodyIncludeRadio = radio("Include as Well", "Also put the original HTML of the mail in an <htmlBody> element, next to the plain-text <body>, so tables and links keep their structure.");
        htmlBodyConvertRadio.setSelected(true);
        ButtonGroup htmlBodyGroup = new ButtonGroup();
        htmlBodyPanel = radioPanel(htmlBodyGroup, htmlBodyConvertRadio, htmlBodyIncludeRadio);

        attachmentsLabel = new JLabel("Attachments:");
        attachmentsSkipRadio = radio("Skip", "Leave the attachments out of the message; only the text of the mail is in it.");
        attachmentsIncludeRadio = radio("Include", "Also put every attachment, base64 encoded, in an <attachments> element of the message. Decode one in a transformer with FileUtil.decode().");
        attachmentsSkipRadio.setSelected(true);
        ButtonGroup attachmentsGroup = new ButtonGroup();
        attachmentsPanel = radioPanel(attachmentsGroup, attachmentsSkipRadio, attachmentsIncludeRadio);

        maxAttachmentSizeLabel = new JLabel("Max Attachment Size (KB):");
        maxAttachmentSizeField = new MirthTextField();
        maxAttachmentSizeField.setToolTipText("A larger attachment is listed without its content, so a huge file does not end up in the message database. 0 is no limit.");
    }

    private MirthRadioButton radio(String text, String toolTip) {
        MirthRadioButton radio = new MirthRadioButton(text);
        radio.setBackground(UIConstants.BACKGROUND_COLOR);
        radio.setFocusable(false);
        radio.setToolTipText(toolTip);
        radio.addActionListener(evt -> updateActionFields());
        return radio;
    }

    private static JPanel radioPanel(ButtonGroup group, MirthRadioButton... radios) {
        JPanel panel = new JPanel(new MigLayout("insets 0, novisualpadding, hidemode 3, gap 6 0"));
        panel.setBackground(UIConstants.BACKGROUND_COLOR);
        for (MirthRadioButton radio : radios) {
            group.add(radio);
            panel.add(radio);
        }
        return panel;
    }

    private void initLayout() {
        // No "fill": with it, MigLayout stretches every row and column over the free space.
        setLayout(new MigLayout("insets 0, novisualpadding, hidemode 3, gap 6 6", "6[]13[]"));

        add(protocolLabel, "right");
        add(protocolComboBox, "w 75!, wrap");
        add(hostLabel, "right");
        add(hostField, "w 200!, split 2");
        add(testConnectionButton, "gapleft 6, wrap");
        add(portLabel, "right");
        add(portField, "w 75!, wrap");
        add(sslLabel, "right");
        add(sslCheckBox, "wrap");
        add(usernameLabel, "right");
        add(usernameField, "w 200!, wrap");
        add(passwordLabel, "right");
        add(passwordField, "w 200!, wrap");
        add(folderLabel, "right");
        add(folderField, "w 200!, wrap");
        add(unreadLabel, "right");
        add(unreadCheckBox, "wrap");
        add(includeHeadersLabel, "right");
        add(includeHeadersPanel, "wrap");
        add(htmlBodyLabel, "right");
        add(htmlBodyPanel, "wrap");
        add(attachmentsLabel, "right");
        add(attachmentsPanel, "wrap");
        add(maxAttachmentSizeLabel, "right");
        add(maxAttachmentSizeField, "w 75!, wrap");
        add(afterProcessingLabel, "right");
        add(afterProcessingPanel, "wrap");
        add(moveToFolderLabel, "right");
        add(moveToFolderField, "w 200!, wrap");
        add(errorActionLabel, "right");
        add(errorActionPanel, "wrap");
        add(errorMoveToFolderLabel, "right");
        add(errorMoveToFolderField, "w 200!, wrap");
    }

    private boolean loading;

    private JLabel protocolLabel;
    private MirthComboBox<String> protocolComboBox;
    private JLabel hostLabel;
    private MirthTextField hostField;
    private JButton testConnectionButton;
    private JLabel portLabel;
    private MirthTextField portField;
    private JLabel sslLabel;
    private MirthCheckBox sslCheckBox;
    private JLabel usernameLabel;
    private MirthTextField usernameField;
    private JLabel passwordLabel;
    private MirthPasswordField passwordField;
    private JLabel folderLabel;
    private MirthTextField folderField;
    private JLabel unreadLabel;
    private MirthCheckBox unreadCheckBox;
    private JLabel afterProcessingLabel;
    private JPanel afterProcessingPanel;
    private MirthRadioButton afterNoneRadio;
    private MirthRadioButton afterMarkReadRadio;
    private MirthRadioButton afterMoveRadio;
    private MirthRadioButton afterDeleteRadio;
    private JLabel moveToFolderLabel;
    private MirthTextField moveToFolderField;
    private JLabel errorActionLabel;
    private JPanel errorActionPanel;
    private MirthRadioButton errorNoneRadio;
    private MirthRadioButton errorMoveRadio;
    private MirthRadioButton errorDeleteRadio;
    private JLabel errorMoveToFolderLabel;
    private MirthTextField errorMoveToFolderField;
    private JLabel includeHeadersLabel;
    private JPanel includeHeadersPanel;
    private MirthRadioButton includeHeadersYesRadio;
    private MirthRadioButton includeHeadersNoRadio;
    private JLabel htmlBodyLabel;
    private JPanel htmlBodyPanel;
    private MirthRadioButton htmlBodyConvertRadio;
    private MirthRadioButton htmlBodyIncludeRadio;
    private JLabel attachmentsLabel;
    private JPanel attachmentsPanel;
    private MirthRadioButton attachmentsSkipRadio;
    private MirthRadioButton attachmentsIncludeRadio;
    private JLabel maxAttachmentSizeLabel;
    private MirthTextField maxAttachmentSizeField;
}
