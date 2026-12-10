/*
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
 * If a copy of the MPL was not distributed with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 */

package com.mirth.connect.connectors.email.shared;

import javax.ws.rs.Consumes;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.MediaType;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.tags.Tag;

import com.mirth.connect.client.core.ClientException;
import com.mirth.connect.client.core.Operation.ExecuteType;
import com.mirth.connect.client.core.Permissions;
import com.mirth.connect.client.core.api.BaseServletInterface;
import com.mirth.connect.client.core.api.MirthOperation;
import com.mirth.connect.client.core.api.Param;
import com.mirth.connect.util.ConnectionTestResponse;

/**
 * The Email Reader's service in the engine's REST API, like the File Reader's Test Read: used by the
 * Test Connection button of the Swing and the web settings panel. Registered in source.xml
 * (apiProvider); the implementation is {@code server.EmailConnectorServlet}.
 */
@Path("/connectors/emailreader")
@Tag(name = "Connector Services")
@Consumes({ MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON })
@Produces({ MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON })
public interface EmailConnectorServletInterface extends BaseServletInterface {

    String PLUGIN_POINT = "Email Reader Connector Service";

    @POST
    @Path("/_testConnection")
    @Operation(summary = "Connects and logs in to the POP3 or IMAP server of the Email Reader properties and opens the folder that is read. Changes nothing on the server.")
    @MirthOperation(name = "testEmailReaderConnection", display = "Test Email Reader Connection", permission = Permissions.CHANNELS_MANAGE, type = ExecuteType.ASYNC, auditable = false)
    ConnectionTestResponse testConnection(// @formatter:off
            @Param("channelId") @Parameter(description = "The ID of the channel.", required = true) @QueryParam("channelId") String channelId,
            @Param("channelName") @Parameter(description = "The name of the channel.", required = true) @QueryParam("channelName") String channelName,
            @Param("properties") @RequestBody(description = "The Email Reader properties to use.", required = true) EmailReceiverProperties properties) throws ClientException;
    // @formatter:on
}
