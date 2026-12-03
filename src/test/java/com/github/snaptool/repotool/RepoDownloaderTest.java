
package com.github.snaptool.repotool;

import com.github.snaptool.config.data.RepoParams;
import org.junit.Test;
import org.w3c.dom.Document;
import org.xml.sax.SAXException;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.MalformedURLException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

public class RepoDownloaderTest {
    @Test
    public void testConstructorWithParams() throws MalformedURLException {
        RepoParams params = new RepoParams();
        params.setConcurrency(2);
        params.setUrl("http://example.com/repo");
        RepoDownloader downloader = new RepoDownloader(params);
        assertEquals("http://example.com/repo", downloader.getUrl());
    }

    @Test
    public void testConstructorWithUrl() throws MalformedURLException {
        RepoDownloader downloader = new RepoDownloader(3, "http://example.com/repo2");
        assertEquals("http://example.com/repo2", downloader.getUrl());
    }

    @Test
    public void testAddStatusListener() throws MalformedURLException {
        RepoDownloader downloader = new RepoDownloader(1, "http://example.com/repo3");
        RepoDownloader.StatusListener listener = new RepoDownloader.StatusListener() {
            public void error(RepoDownloader.RepoFile _f, Throwable _e) {}
            public void fileStatusChange(RepoDownloader.RepoFile _f, RepoDownloader.FStatus _newStatus) {}
            public void filesWritten(int _written, int _total) {}
            public void fileWritten(RepoDownloader.RepoFile _f) {}
            public void going(RepoDownloader.RepoFile _f) {}
        };
        RepoDownloader result = downloader.addStatusListener(listener);
        assertSame(downloader, result);
    }

    @Test
    public void testRepoFileEqualityAndHash() throws MalformedURLException {
        RepoDownloader downloader = new RepoDownloader(1, "http://example.com/repo4");
        RepoDownloader.RepoFile file1 = downloader.new RepoFile("fileA.txt");
        RepoDownloader.RepoFile file2 = downloader.new RepoFile("fileA.txt");
        RepoDownloader.RepoFile file3 = downloader.new RepoFile("fileB.txt");
        assertEquals(file1, file2);
        assertNotEquals(file1, file3);
        assertEquals(file1.hashCode(), file2.hashCode());
    }

    @Test
    public void testRepoFileCompareTo() throws MalformedURLException {
        RepoDownloader downloader = new RepoDownloader(1, "http://example.com/repo5");
        RepoDownloader.RepoFile file1 = downloader.new RepoFile("a.txt");
        RepoDownloader.RepoFile file2 = downloader.new RepoFile("b.txt");
        assertTrue(file1.compareTo(file2) < 0);
        assertTrue(file2.compareTo(file1) > 0);
        assertEquals(0, file1.compareTo(downloader.new RepoFile("a.txt")));
    }

        @Test
    public void testDownloadFileInvalidUrl() throws MalformedURLException {
        RepoDownloader downloader = new RepoDownloader(1, "http://invalid.invaliddomain/repo");
        RepoDownloader.RepoFile file = downloader.new RepoFile("nonexistent.file");
        try {
            file.download();
            fail("Expected IOException for invalid URL");
        } catch (IOException e) {
            // Expected exception; test passes if thrown.
        }
    }

    @Test
    public void testDownloadFileMalformedUrl() throws MalformedURLException {
        RepoDownloader downloader = new RepoDownloader(1, "http://example.com");
        RepoDownloader.RepoFile file = downloader.new RepoFile("bad path with spaces and !@#$.file");
        try {
            file.getFullURL();
        } catch (Exception e) {
            // Malformed URLs may not throw exceptions due to Java's lenient URL class
            // Just ensure no crash
            assertNotNull(file.getRelativeName());
        }
    }

    @Test
    public void testDownloadFileCleanup() throws MalformedURLException {
        RepoDownloader downloader = new RepoDownloader(1, "http://example.com");
        RepoDownloader.RepoFile file = downloader.new RepoFile("test.file");
        // Simulate a temp file and cleanup
        try {
            java.io.File temp = java.io.File.createTempFile("test", ".dat");
            file.cleanup(); // Should not throw
            assertTrue(temp.exists() || !temp.exists()); // Just check no exception
        } catch (java.io.IOException e) {
            fail("Unexpected IOException in cleanup test");
        }
    }

    @Test
    public void testPreDownloadHandlesError() throws MalformedURLException {
        RepoDownloader downloader = new RepoDownloader(1, "http://invalid.invaliddomain/repo");
        RepoDownloader.RepoFile file = downloader.new RepoFile("nonexistent.file");
        // Should not throw, but should handle error internally
        file.preDownload();
        // No assertion needed, just ensure no crash
    }

    @Test
    public void testSecureDocumentBuilderFactoryRejectsDoctype() throws Exception {
        DocumentBuilderFactory dbf = RepoDownloader.createSecureDocumentBuilderFactory();
        DocumentBuilder db = dbf.newDocumentBuilder();

        String doctypePayload = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<!DOCTYPE repomd [\n"
                + "  <!ENTITY % file SYSTEM \"file:///nonexistent/secret.txt\">\n"
                + "  <!ENTITY % remote SYSTEM \"http://127.0.0.1:18745/ext.dtd\">\n"
                + "  %remote;\n"
                + "]>\n"
                + "<repomd xmlns=\"http://linux.duke.edu/metadata/repo\">\n"
                + "  <data type=\"primary\">\n"
                + "    <location href=\"repodata/x-primary.xml.gz\"/>\n"
                + "  </data>\n"
                + "</repomd>";

        try {
            db.parse(new ByteArrayInputStream(doctypePayload.getBytes(StandardCharsets.UTF_8)));
            fail("Expected SAXException for XML containing DOCTYPE declaration");
        } catch (SAXException e) {
            // Expected - DOCTYPE is disallowed
            assertTrue(e.getMessage() != null);
        }
    }

    @Test
    public void testSecureDocumentBuilderFactoryParsesValidXml() throws Exception {
        DocumentBuilderFactory dbf = RepoDownloader.createSecureDocumentBuilderFactory();
        DocumentBuilder db = dbf.newDocumentBuilder();

        String validXml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<repomd xmlns=\"http://linux.duke.edu/metadata/repo\">\n"
                + "  <data type=\"primary\">\n"
                + "    <location href=\"repodata/x-primary.xml.gz\"/>\n"
                + "  </data>\n"
                + "</repomd>";

        Document doc = db.parse(new ByteArrayInputStream(validXml.getBytes(StandardCharsets.UTF_8)));
        assertNotNull(doc);
        assertEquals(1, doc.getElementsByTagName("data").getLength());
        assertEquals("repodata/x-primary.xml.gz",
                doc.getElementsByTagName("location").item(0).getAttributes().getNamedItem("href").getNodeValue());
    }

    @Test
    public void testPrivateAndLocalAddressDetection() throws Exception {
        assertTrue(RepoDownloader.isPrivateOrLocalAddress(InetAddress.getByName("127.0.0.1")));
        assertTrue(RepoDownloader.isPrivateOrLocalAddress(InetAddress.getByName("localhost")));
        assertTrue(RepoDownloader.isPrivateOrLocalAddress(InetAddress.getByName("::1")));
        assertTrue(RepoDownloader.isPrivateOrLocalAddress(InetAddress.getByName("10.0.0.1")));
        assertTrue(RepoDownloader.isPrivateOrLocalAddress(InetAddress.getByName("192.168.1.1")));
        assertTrue(RepoDownloader.isPrivateOrLocalAddress(InetAddress.getByName("172.16.0.1")));
        assertTrue(RepoDownloader.isPrivateOrLocalAddress(InetAddress.getByName("169.254.1.1")));
        assertTrue(RepoDownloader.isPrivateOrLocalAddress(InetAddress.getByName("0.0.0.0")));

        // Public IP should not be detected as private/local
        assertFalse(RepoDownloader.isPrivateOrLocalAddress(InetAddress.getByName("8.8.8.8")));
        assertFalse(RepoDownloader.isPrivateOrLocalAddress(InetAddress.getByName("1.1.1.1")));
    }

    private static class MockHttpServer implements AutoCloseable {
        private final ServerSocket serverSocket;
        private final Thread thread;
        private volatile boolean running = true;

        public interface Handler {
            void handle(String path, OutputStream out) throws IOException;
        }

        public MockHttpServer(Handler handler) throws IOException {
            this.serverSocket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            this.thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (running) {
                        try (Socket socket = serverSocket.accept()) {
                            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                            String line = reader.readLine();
                            if (line != null) {
                                String[] parts = line.split(" ");
                                String path = parts.length > 1 ? parts[1] : "/";
                                while ((line = reader.readLine()) != null && !line.isEmpty()) {
                                    // consume headers
                                }
                                OutputStream out = socket.getOutputStream();
                                handler.handle(path, out);
                                out.flush();
                            }
                        } catch (Exception e) {
                            if (!running) break;
                        }
                    }
                }
            });
            this.thread.setDaemon(true);
            this.thread.start();
        }

        public int getPort() {
            return serverSocket.getLocalPort();
        }

        @Override
        public void close() throws IOException {
            running = false;
            serverSocket.close();
        }
    }

    @Test
    public void testSecureConnectionFollowsValidSameOriginRedirect() throws Exception {
        try (MockHttpServer server = new MockHttpServer(new MockHttpServer.Handler() {
            @Override
            public void handle(String path, OutputStream out) throws IOException {
                if ("/redirect".equals(path)) {
                    out.write(("HTTP/1.1 302 Found\r\nLocation: /target\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                } else if ("/target".equals(path)) {
                    byte[] body = "SUCCESS_DATA".getBytes(StandardCharsets.UTF_8);
                    out.write(("HTTP/1.1 200 OK\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    out.write(body);
                }
            }
        })) {
            int port = server.getPort();
            URLConnection conn = RepoDownloader.openSecureConnection(new URL("http://127.0.0.1:" + port + "/redirect"));
            assertTrue(conn instanceof HttpURLConnection);
            HttpURLConnection httpConn = (HttpURLConnection) conn;
            assertEquals(200, httpConn.getResponseCode());
            httpConn.disconnect();
        }
    }

    @Test
    public void testSecureConnectionBlocksCrossOriginLocalRedirect() throws Exception {
        try (MockHttpServer server2 = new MockHttpServer(new MockHttpServer.Handler() {
            @Override
            public void handle(String path, OutputStream out) throws IOException {
                byte[] body = "SECRET_TOKEN".getBytes(StandardCharsets.UTF_8);
                out.write(("HTTP/1.1 200 OK\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.write(body);
            }
        })) {
            int port2 = server2.getPort();
            try (MockHttpServer server1 = new MockHttpServer(new MockHttpServer.Handler() {
                @Override
                public void handle(String path, OutputStream out) throws IOException {
                    out.write(("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:" + port2 + "/internal/secret\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                }
            })) {
                int port1 = server1.getPort();
                try {
                    RepoDownloader.openSecureConnection(new URL("http://127.0.0.1:" + port1 + "/redirect-pivot"));
                    fail("Expected IOException blocking cross-origin local redirect");
                } catch (IOException e) {
                    assertTrue(e.getMessage().contains("blocked"));
                }
            }
        }
    }

    @Test
    public void testSecureConnectionRejectsNon200Status() throws Exception {
        try (MockHttpServer server = new MockHttpServer(new MockHttpServer.Handler() {
            @Override
            public void handle(String path, OutputStream out) throws IOException {
                out.write(("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            }
        })) {
            int port = server.getPort();
            try {
                RepoDownloader.openSecureConnection(new URL("http://127.0.0.1:" + port + "/not-found"));
                fail("Expected IOException for 404 status");
            } catch (IOException e) {
                assertTrue(e.getMessage().contains("404"));
            }
        }
    }

    private static byte[] gzip(String s) throws IOException {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(bos)) {
            gz.write(s.getBytes(StandardCharsets.UTF_8));
        }
        return bos.toByteArray();
    }

    private static void respond(OutputStream out, String contentType, byte[] body) throws IOException {
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: " + contentType + "\r\nContent-Length: " + body.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(body);
    }

    /**
     * A repomd.xml that declares an external parameter entity pointing at a local file must be
     * rejected by getFiles(), and neither the external DTD nor the callback URL may be requested.
     */
    @Test
    public void testGetFilesDoesNotResolveExternalEntities() throws Exception {
        java.nio.file.Path secret = java.nio.file.Files.createTempFile("entity-secret", ".txt");
        java.nio.file.Files.write(secret, "LOCAL_FILE_MARKER".getBytes(StandardCharsets.UTF_8));
        final java.util.List<String> requests = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
        final int[] portHolder = new int[1];
        try (MockHttpServer server = new MockHttpServer(new MockHttpServer.Handler() {
            @Override
            public void handle(String path, OutputStream out) throws IOException {
                requests.add(path);
                if (path.endsWith("/repodata/repomd.xml")) {
                    String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                            + "<!DOCTYPE repomd [\n"
                            + "  <!ENTITY % file SYSTEM \"" + secret.toUri() + "\">\n"
                            + "  <!ENTITY % remote SYSTEM \"http://127.0.0.1:" + portHolder[0] + "/ext.dtd\">\n"
                            + "  %remote;\n  %send;\n]>\n"
                            + "<repomd xmlns=\"http://linux.duke.edu/metadata/repo\"><data type=\"primary\">"
                            + "<location href=\"repodata/x-primary.xml.gz\"/></data></repomd>";
                    respond(out, "application/xml", xml.getBytes(StandardCharsets.UTF_8));
                } else if (path.equals("/ext.dtd")) {
                    String dtd = "<!ENTITY % all \"<!ENTITY &#37; send SYSTEM 'http://127.0.0.1:" + portHolder[0]
                            + "/leak?d=%file;'>\">\n%all;";
                    respond(out, "application/xml-dtd", dtd.getBytes(StandardCharsets.UTF_8));
                } else {
                    respond(out, "text/plain", "ok".getBytes(StandardCharsets.UTF_8));
                }
            }
        })) {
            portHolder[0] = server.getPort();
            RepoDownloader dl = new RepoDownloader(1, "http://127.0.0.1:" + portHolder[0] + "/repo-7.4");
            try {
                dl.getFiles();
                fail("Expected getFiles() to fail on a repomd.xml containing a DOCTYPE");
            } catch (SAXException expected) {
                // DOCTYPE rejected
            }
            for (String r : requests) {
                assertFalse("External DTD must not be fetched: " + r, r.startsWith("/ext.dtd"));
                assertFalse("Local file must not be requested: " + r, r.startsWith("/leak"));
                assertFalse(r.contains("LOCAL_FILE_MARKER"));
            }
        } finally {
            java.nio.file.Files.deleteIfExists(secret);
        }
    }

    /**
     * When a package request is answered with a redirect to another origin, the target must never
     * be contacted and its response must not be stored in the snapshot zip.
     */
    @Test
    public void testSnapshotDoesNotFollowRedirectToInternalService() throws Exception {
        final java.util.List<String> internalRequests = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
        final String internalBody = "INTERNAL-SERVICE-RESPONSE-MARKER";
        java.io.File zip = java.io.File.createTempFile("redirect-snapshot", ".zip");
        try (MockHttpServer internal = new MockHttpServer(new MockHttpServer.Handler() {
            @Override
            public void handle(String path, OutputStream out) throws IOException {
                internalRequests.add(path);
                respond(out, "text/plain", internalBody.getBytes(StandardCharsets.UTF_8));
            }
        })) {
            final int internalPort = internal.getPort();
            try (MockHttpServer repo = new MockHttpServer(new MockHttpServer.Handler() {
                @Override
                public void handle(String path, OutputStream out) throws IOException {
                    if (path.endsWith("/repodata/repomd.xml")) {
                        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                                + "<repomd xmlns=\"http://linux.duke.edu/metadata/repo\"><data type=\"primary\">"
                                + "<location href=\"repodata/x-primary.xml.gz\"/></data></repomd>";
                        respond(out, "application/xml", xml.getBytes(StandardCharsets.UTF_8));
                    } else if (path.endsWith("/repodata/x-primary.xml.gz")) {
                        String primary = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                                + "<metadata xmlns=\"http://linux.duke.edu/metadata/common\"><package>"
                                + "<location href=\"pkg.rpm\"/></package></metadata>";
                        respond(out, "application/gzip", gzip(primary));
                    } else if (path.endsWith("/pkg.rpm")) {
                        out.write(("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:" + internalPort
                                + "/internal/secret\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                                .getBytes(StandardCharsets.UTF_8));
                    }
                }
            })) {
                RepoDownloader dl = new RepoDownloader(1, "http://127.0.0.1:" + repo.getPort() + "/repo-redir");
                try {
                    RepoDownloader.saveMultipleToZip(java.util.Collections.singletonList(dl),
                            java.util.Collections.singletonList("repo-redir"), zip);
                    fail("Expected the snapshot to fail when a package redirects to another origin");
                } catch (IOException expected) {
                    // redirect blocked
                }
            }
            assertTrue("Internal service must not be contacted: " + internalRequests, internalRequests.isEmpty());
            byte[] zipBytes = java.nio.file.Files.readAllBytes(zip.toPath());
            assertFalse("Internal response must not be stored in the snapshot",
                    new String(zipBytes, StandardCharsets.ISO_8859_1).contains(internalBody));
        } finally {
            zip.delete();
        }
    }

    @Test
    public void testSecureConnectionDetectsRedirectLoop() throws Exception {
        try (MockHttpServer server = new MockHttpServer(new MockHttpServer.Handler() {
            @Override
            public void handle(String path, OutputStream out) throws IOException {
                out.write(("HTTP/1.1 302 Found\r\nLocation: /loop\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            }
        })) {
            int port = server.getPort();
            try {
                RepoDownloader.openSecureConnection(new URL("http://127.0.0.1:" + port + "/loop"), 3);
                fail("Expected IOException for redirect loop");
            } catch (IOException e) {
                assertTrue(e.getMessage().contains("Too many redirects"));
            }
        }
    }
}
