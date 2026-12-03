//
// ========================================================================
// Copyright (c) 1995 Mort Bay Consulting Pty Ltd and others.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License v. 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0, or the Apache License, Version 2.0
// which is available at https://www.apache.org/licenses/LICENSE-2.0.
//
// SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
// ========================================================================
//

package org.eclipse.jetty.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.eclipse.jetty.http.HttpCompliance;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.http.HttpTester;
import org.eclipse.jetty.logging.StacklessLogging;
import org.eclipse.jetty.server.handler.AbstractHandler;
import org.eclipse.jetty.util.IO;
import org.eclipse.jetty.util.component.LifeCycle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertNull;

public class ChunkSizeExtensionTest
{
    private Server _server;
    private LocalConnector _connector;
    private final BlockingQueue<String> _uris = new LinkedBlockingQueue<>();
    private final BlockingQueue<String> _contents = new LinkedBlockingQueue<>();
    private final BlockingQueue<Object> _violations = new LinkedBlockingQueue<>();

    public void start() throws Exception
    {
        _server = new Server();
        HttpConnectionFactory httpConnectionFactory = new HttpConnectionFactory();
        httpConnectionFactory.setRecordHttpComplianceViolations(true);
        _connector = new LocalConnector(_server, httpConnectionFactory);
        _server.addConnector(_connector);
        _server.setHandler(new ConsumeAllHandler());
        _server.start();
    }

    @AfterEach
    public void dispose() throws Exception
    {
        LifeCycle.stop(_server);
    }

    private class ConsumeAllHandler extends AbstractHandler
    {
        @Override
        public void handle(String target, Request baseRequest, HttpServletRequest request, HttpServletResponse response) throws IOException
        {
            baseRequest.setHandled(true);
            _uris.add(request.getRequestURI());
            Object violations = request.getAttribute(HttpCompliance.VIOLATIONS_ATTR);
            if (violations != null)
                _violations.add(violations);
            String content;
            try
            {
                content = new String(IO.readBytes(request.getInputStream()), StandardCharsets.ISO_8859_1);
            }
            catch (Exception x)
            {
                // The request content could not be parsed.
                response.sendError(HttpStatus.BAD_REQUEST_400);
                return;
            }
            _contents.add(content);
            response.setStatus(HttpStatus.OK_200);
        }
    }

    private HttpTester.Response getResponse(String request) throws Exception
    {
        try (StacklessLogging ignored = new StacklessLogging(HttpChannel.class))
        {
            return HttpTester.parseResponse(_connector.getResponse(request));
        }
    }

    private static String bws(String request, boolean bws)
    {
        return request.replace("$W", bws ? "\t" : "");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testExtensionNoValue(boolean bws) throws Exception
    {
        start();

        String request = bws(
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "10$W;$Wext\r\n" +
            "0123456789ABCDEF\r\n" +
            "0\r\n" +
            "\r\n", bws);
        HttpTester.Response response = getResponse(request);

        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(_contents.poll(5, TimeUnit.SECONDS), equalTo("0123456789ABCDEF"));
        assertNull(_violations.poll());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testExtensionWithValue(boolean bws) throws Exception
    {
        start();

        String request = bws(
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "1$W;$Wext$W=$Wval\r\n" +
            "X\r\n" +
            "0\r\n" +
            "\r\n", bws);
        HttpTester.Response response = getResponse(request);

        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(_contents.poll(5, TimeUnit.SECONDS), equalTo("X"));
        assertNull(_violations.poll());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testExtensionWithQuotedValue(boolean bws) throws Exception
    {
        start();

        String request = bws(
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "1$W;$Wext$W=$W\"val\"\r\n" +
            "X\r\n" +
            "0\r\n" +
            "\r\n", bws);
        HttpTester.Response response = getResponse(request);

        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(_contents.poll(5, TimeUnit.SECONDS), equalTo("X"));
        assertNull(_violations.poll());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testMultipleExtensionsNoValues(boolean bws) throws Exception
    {
        start();

        String request = bws(
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "4$W;$Wext1$W;$Wext2\r\n" +
            "0123\r\n" +
            "0\r\n" +
            "\r\n", bws);
        HttpTester.Response response = getResponse(request);

        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(_contents.poll(5, TimeUnit.SECONDS), equalTo("0123"));
        assertNull(_violations.poll());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testMultipleExtensionsWithValues(boolean bws) throws Exception
    {
        start();

        String request = bws(
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "4$W;$Wext1$W=$W1$W;$Wext2$W=$W2\r\n" +
            "0123\r\n" +
            "0\r\n" +
            "\r\n", bws);
        HttpTester.Response response = getResponse(request);

        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(_contents.poll(5, TimeUnit.SECONDS), equalTo("0123"));
        assertNull(_violations.poll());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testMultipleExtensionsWithQuotes(boolean bws) throws Exception
    {
        start();

        String request = bws(
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "4$W;$Wext1$W=$W\"1\"$W;$Wext2$W=$W\"2\"\r\n" +
            "0123\r\n" +
            "0\r\n" +
            "\r\n", bws);
        HttpTester.Response response = getResponse(request);

        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(_contents.poll(5, TimeUnit.SECONDS), equalTo("0123"));
        assertNull(_violations.poll());
    }

    @Test
    public void testEmptyExtension() throws Exception
    {
        start();

        // Cannot legally have an empty extension block after the ';' character.
        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "a;\r\n" +
            "0123456789\r\n" +
            "0\r\n" +
            "\r\n";
        HttpTester.Response response = getResponse(request);

        assertThat(response.getStatus(), equalTo(HttpStatus.BAD_REQUEST_400));
        assertNull(_contents.poll());
        assertNull(_violations.poll());
    }

    @Test
    public void testQuotesWithinQuotes() throws Exception
    {
        start();

        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "1;a=\"\\\"val\\\"\"\r\n" +
            "X\r\n" +
            "0\r\n" +
            "\r\n";
        HttpTester.Response response = getResponse(request);

        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(_contents.poll(5, TimeUnit.SECONDS), equalTo("X"));
        assertNull(_violations.poll());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void testTerminalChunkWithExtension(boolean quoted) throws Exception
    {
        start();

        String request = (
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "a\r\n" +
            "0123456789\r\n" +
            "0;ext=$Q1$Q\r\n" +
            "\r\n").replace("$Q", quoted ? "\"" : "");
        HttpTester.Response response = getResponse(request);

        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(_contents.poll(5, TimeUnit.SECONDS), equalTo("0123456789"));
        assertNull(_violations.poll());
    }

    @Test
    public void testTerminalChunkWithExtensionNoValue() throws Exception
    {
        start();

        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "a\r\n" +
            "0123456789\r\n" +
            "0;ext\r\n" +
            "\r\n";
        HttpTester.Response response = getResponse(request);

        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(_contents.poll(5, TimeUnit.SECONDS), equalTo("0123456789"));
        assertNull(_violations.poll());
    }

    @Test
    public void testTerminalChunkWithExtensionWithTrailers() throws Exception
    {
        start();

        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "a\r\n" +
            "0123456789\r\n" +
            "0;ext\r\n" +
            "Trailer: value\r\n" +
            "\r\n";
        HttpTester.Response response = getResponse(request);

        assertThat(response.getStatus(), equalTo(HttpStatus.OK_200));
        assertThat(_contents.poll(5, TimeUnit.SECONDS), equalTo("0123456789"));
        assertNull(_violations.poll());
    }

    @Test
    public void testQuotedExtensionWithCRLFDoesNotSmuggleRequest() throws Exception
    {
        start();

        // A CRLF inside a quoted chunk extension value must be rejected,
        // rather than terminating the chunk size line, which would make
        // the server process "GET /smuggled" as a second request.
        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "1;a=\"\r\n" +
            "X\r\n" +
            "0\r\n" +
            "\r\n" +
            "GET /smuggled HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "\r\n";

        String output;
        try (StacklessLogging ignored = new StacklessLogging(HttpChannel.class))
        {
            LocalConnector.LocalEndPoint endPoint = _connector.executeRequest(request);
            endPoint.waitUntilClosedOrIdleFor(1, TimeUnit.SECONDS);
            output = endPoint.takeOutputString();
        }

        HttpTester.Response response = HttpTester.parseResponse(output);
        assertThat(response.getStatus(), equalTo(HttpStatus.BAD_REQUEST_400));
        // Only one response must have been generated.
        assertThat(output.indexOf("HTTP/1.1 ", 1), equalTo(-1));
        assertThat(_uris, contains("/"));
        assertNull(_contents.poll());
    }

    @Test
    public void testChunkDataNotTerminatedByCRLF() throws Exception
    {
        start();

        // The chunk data must be followed by a CRLF, otherwise the bytes
        // following the chunk data would be parsed as the next chunk size.
        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "5\r\n" +
            "12345" +
            "6\r\n" +
            "ABCDEF\r\n" +
            "0\r\n" +
            "\r\n";
        HttpTester.Response response = getResponse(request);

        assertThat(response.getStatus(), equalTo(HttpStatus.BAD_REQUEST_400));
        assertNull(_contents.poll());
    }

    @Test
    public void testChunkExtensionTooLarge() throws Exception
    {
        start();

        // Chunk extensions are accounted as header bytes and cannot be unbounded.
        int requestHeaderSize = _connector.getConnectionFactory(HttpConnectionFactory.class).getHttpConfiguration().getRequestHeaderSize();
        String request =
            "POST / HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "1;ext=" + "x".repeat(requestHeaderSize) + "\r\n" +
            "X\r\n" +
            "0\r\n" +
            "\r\n";
        HttpTester.Response response = getResponse(request);

        assertThat(response.getStatus(), not(equalTo(HttpStatus.OK_200)));
        assertThat(String.valueOf(response.getStatus()), startsWith("4"));
        assertNull(_contents.poll());
    }
}
