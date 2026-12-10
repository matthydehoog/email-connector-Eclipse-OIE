/*
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
 * If a copy of the MPL was not distributed with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 */

package com.mirth.connect.connectors.email.server;

import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.SecurityContext;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.mirth.connect.connectors.email.shared.EmailConnectorServletInterface;
import com.mirth.connect.connectors.email.shared.EmailReceiverProperties;
import com.mirth.connect.server.api.MirthServlet;
import com.mirth.connect.util.ConnectionTestResponse;

/** The Test Connection service of the settings panels (see {@link EmailConnectorServletInterface}). */
public class EmailConnectorServlet extends MirthServlet implements EmailConnectorServletInterface {

    private static final Logger logger = LogManager.getLogger(EmailConnectorServlet.class);

    public EmailConnectorServlet(@Context HttpServletRequest request, @Context SecurityContext sc) {
        super(request, sc, PLUGIN_POINT);
    }

    @Override
    public ConnectionTestResponse testConnection(String channelId, String channelName, EmailReceiverProperties properties) {
        if (properties == null) {
            return new ConnectionTestResponse(ConnectionTestResponse.Type.FAILURE, "No Email Reader settings received");
        }
        try {
            return new ConnectionTestResponse(ConnectionTestResponse.Type.SUCCESS, EmailPoller.testConnection(properties));
        } catch (Exception e) {
            // Never the password: the message names the server, the user and the folder only.
            logger.debug("Email Reader connection test of channel {} failed", channelName, e);
            return new ConnectionTestResponse(ConnectionTestResponse.Type.FAILURE, EmailPoller.reason(e));
        }
    }
}
