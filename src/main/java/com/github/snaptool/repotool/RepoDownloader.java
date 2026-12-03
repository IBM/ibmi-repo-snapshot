package com.github.snaptool.repotool;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedList;
import java.util.List;
import java.util.SortedSet;
import java.util.Stack;
import java.util.TreeSet;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import com.github.snaptool.config.data.RepoParams;

public class RepoDownloader {

    // Progress callback interface
    // Now reports bytesDownloaded and totalBytes for overall progress
    public interface DownloadProgressListener {
        void onProgress(String repoId, String fileName, long bytesDownloaded, long totalBytesForRepo);
    }

    private DownloadProgressListener progressListener;

    public void setDownloadProgressListener(DownloadProgressListener listener) {
        this.progressListener = listener;
    }

    // Track overall progress
    private long totalBytesToDownload = -1;
    private long bytesDownloaded = 0;

    public long getTotalBytesToDownload() {
        return totalBytesToDownload;
    }

    // Precompute total bytes before starting download batch
    public void prepareDownload() {
        bytesDownloaded = 0;
        try {
            long total = 0;
            for (RepoFile f : getFiles()) {
                int sz = f.getSize();
                if (sz < 0) {
                    // Try to fetch size if not already set
                    URLConnection conn = null;
                    try {
                        conn = openSecureConnection(f.getFullURL());
                        sz = conn.getContentLength();
                        f.m_size = sz;
                    } catch (Exception ex) {
                        sz = 0;
                    } finally {
                        if (conn instanceof HttpURLConnection) {
                            ((HttpURLConnection) conn).disconnect();
                        }
                    }
                }
                total += Math.max(sz, 0);
            }
            totalBytesToDownload = total;
        } catch (Exception ex) {
            totalBytesToDownload = 0;
        }
    }

    /**
     * Returns the original URL string for this downloader.
     */
    /**
     * Returns the original URL string for this downloader.
     */


    enum FStatus {
        DOWNLOAD_COMPLETE, DOWNLOADING, NOT_STARTED, QUEUED
    }
    public class RepoFile implements Comparable<RepoFile> {
        private volatile int m_bytesRead = 0;
        private final Stack<Runnable> m_cleanupTasks = new Stack<Runnable>();
        private File m_file = null;
        private final String m_relativeName;
        private volatile int m_size = -1;
        private volatile FStatus m_status = FStatus.NOT_STARTED;

        public RepoFile(final String m_relativeName) {
            super();
            this.m_relativeName = m_relativeName;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> cleanup()));
            fireFileStatusChange(this, m_status);
        }

        public void cleanup() {
            m_file = null;
            while (!m_cleanupTasks.isEmpty()) {
                m_cleanupTasks.pop().run();
            }
        }

        @Override
        public int compareTo(final RepoFile _o) {
            return m_relativeName.compareTo(_o.m_relativeName);
        }

        public File download() throws IOException {
            synchronized (this) {
                if (null != m_file) {
                    return m_file;
                }
            }
            m_status = FStatus.QUEUED;

            synchronized (this) {
                final File ret = File.createTempFile("dd78", ".dat");
                m_cleanupTasks.add(new Runnable() {
                    @Override
                    public void run() {
                        ret.delete();
                    }
                });
                URLConnection in = null;
                try (FileOutputStream fos = new FileOutputStream(ret)) {
                    in = openSecureConnection(getFullURL());
                    m_size = in.getContentLength();
                    final InputStream src = in.getInputStream();
                    final byte[] buf = new byte[1024 * 1024];
                    int bytesRead;
                    boolean firstChunk = true;
                    while ((bytesRead = src.read(buf)) > 0) {
                        m_bytesRead += bytesRead;
                        fos.write(buf, 0, bytesRead);
                        if (firstChunk) {
                            m_status = FStatus.DOWNLOADING;
                            fireFileStatusChange(this, m_status);
                            firstChunk = false;
                        } else {
                            // Fire status for every chunk
                            fireFileStatusChange(this, FStatus.DOWNLOADING);
                        }
                        fireGoing(this);
                        // Progress callback (per file)
                        if (progressListener != null && m_size > 0) {
                            synchronized (RepoDownloader.this) {
                                RepoDownloader.this.bytesDownloaded += bytesRead;
                                long totalBytes = RepoDownloader.this.getTotalBytesToDownload();
                                long clampedDownloaded = Math.min(RepoDownloader.this.bytesDownloaded, totalBytes);
                                progressListener.onProgress(m_relativeName, m_relativeName, clampedDownloaded, totalBytes);
                            }
                        }
                    }
                    m_status = FStatus.DOWNLOAD_COMPLETE;
                    fireFileStatusChange(this, m_status);
                } finally {
                    if (in instanceof HttpURLConnection) {
                        ((HttpURLConnection) in).disconnect();
                    }
                }
                return m_file = ret;
            }
        }

        @Override
        public boolean equals(final Object _o) {
            if (null == _o) {
                return false;
            }
            if (!(_o instanceof RepoFile)) {
                return false;
            }
            return m_relativeName.equals(((RepoFile) _o).m_relativeName);
        }

        public int getBytesRead() {
            return m_bytesRead;
        }

        public URL getFullURL() throws MalformedURLException {
            return new URL(m_url + "/" + m_relativeName);
        }

        public String getRelativeName() {
            return m_relativeName;
        }

        public int getSize() {
            return m_size;
        }

        @Override
        public int hashCode() {
            return m_relativeName.hashCode();
        }

        public void preDownload() {
            try {
                download();
            } catch (final IOException _e) {
                fireError(this, _e);
            }
        }

        @Override
        public String toString() {
            return m_relativeName;
        }
    }
    public interface StatusListener {
        public void error(RepoFile _f, Throwable _e);

        public void fileStatusChange(RepoFile _f, FStatus _newStatus);

        public void filesWritten(int _written, int _total);

        public void fileWritten(RepoFile _f);

        public void going(RepoFile _f);
    }
    private int m_concurrency;
    private final ThreadPoolExecutor m_downloadThreads;

    private List<StatusListener> m_listeners = new LinkedList<StatusListener>();

    //private final ThreadPoolExecutor m_listenerUpdateThreads;

    private String m_url;

    /**
     * Returns the original URL string for this downloader.
     */
    public String getUrl() {
        return m_url;
    }

    public RepoDownloader(final int _concurrency, final String _url) {
        m_concurrency = _concurrency;
        m_url = _url;
        m_downloadThreads = new ThreadPoolExecutor(
            m_concurrency, m_concurrency,
            40, TimeUnit.SECONDS,
            new LinkedBlockingQueue<Runnable>(),
            new ThreadFactory() {
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "download thread");
                    t.setDaemon(true);
                    return t;
                }
            }
        );
    }

    public RepoDownloader(RepoParams _params) {
        this(_params.getConcurrency(), _params.getUrl());
    }

    public RepoDownloader addStatusListener(StatusListener _l) {
        synchronized (m_listeners) {
            m_listeners.add(_l);
            return this;
        }
    }

    public void fireError(final RepoFile _f, Throwable _e) {
        synchronized (m_listeners) {
            for (StatusListener listener : m_listeners) {
                // Multi-threaded version:
                /*
                m_listenerUpdateThreads.execute(new Runnable() {
                    @Override
                    public void run() {
                        listener.error(_f, _e);
                    }
                });
                */
                // Single-threaded version:
                listener.error(_f, _e);
            }
        }
    }

    public void fireFileStatusChange(final RepoFile _file, final FStatus _status) {
        synchronized (m_listeners) {
            for (StatusListener listener : m_listeners) {
                // Multi-threaded version:
                /*
                m_listenerUpdateThreads.execute(new Runnable() {
                    @Override
                    public void run() {
                        listener.fileStatusChange(_file, _status);
                    }
                });
                */
                // Single-threaded version:
                listener.fileStatusChange(_file, _status);
            }
        }
    }

    public void fireFilesWritten(final int _written, int _total) {
        synchronized (m_listeners) {
            for (StatusListener listener : m_listeners) {
                // Multi-threaded version:
                /*
                m_listenerUpdateThreads.execute(new Runnable() {
                    @Override
                    public void run() {
                        listener.filesWritten(_written, _total);
                    }
                });
                */
                // Single-threaded version:
                listener.filesWritten(_written, _total);
            }
        }
    }

    public void fireFileWritten(final RepoFile _f) {
        synchronized (m_listeners) {
            for (StatusListener listener : m_listeners) {
                // Multi-threaded version:
                /*
                m_listenerUpdateThreads.execute(new Runnable() {
                    @Override
                    public void run() {
                        listener.fileWritten(_f);
                    }
                });
                */
                // Single-threaded version:
                listener.fileWritten(_f);
            }
        }
    }

    public void fireGoing(final RepoFile _f) {
        synchronized (m_listeners) {
            for (StatusListener listener : m_listeners) {
                // Multi-threaded version:
                /*
                m_listenerUpdateThreads.execute(new Runnable() {
                    @Override
                    public void run() {
                        listener.going(_f);
                    }
                });
                */
                // Single-threaded version:
                listener.going(_f);
            }
        }
    }

    public static DocumentBuilderFactory createSecureDocumentBuilderFactory() throws ParserConfigurationException {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        dbf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);
        try {
            dbf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            dbf.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        } catch (IllegalArgumentException ignored) {
            // Some parsers/JDKs may not support these attributes
        }
        return dbf;
    }

    public static boolean isPrivateOrLocalAddress(InetAddress addr) {
        if (addr.isLoopbackAddress() ||
            addr.isAnyLocalAddress() ||
            addr.isLinkLocalAddress() ||
            addr.isSiteLocalAddress() ||
            addr.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = addr.getAddress();
        if (bytes.length == 4) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            // 0.0.0.0/8
            if (b0 == 0) return true;
            // 100.64.0.0/10 (Carrier-Grade NAT)
            if (b0 == 100 && (b1 >= 64 && b1 <= 127)) return true;
            // 192.0.0.0/24 (IETF Protocol Assignments)
            if (b0 == 192 && b1 == 0 && (bytes[2] & 0xFF) == 0) return true;
            // 198.18.0.0/15 (Benchmarking)
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return true;
            // 240.0.0.0/4 (Reserved)
            if (b0 >= 240) return true;
        } else if (bytes.length == 16) {
            // IPv6 Unique Local Address fc00::/7
            if ((bytes[0] & 0xFE) == 0xFC) return true;
        }
        return false;
    }

    public static boolean isLocalOrPrivateUrl(URL url) {
        String host = url.getHost();
        if (host == null || host.isEmpty()) {
            return false;
        }
        if (host.equalsIgnoreCase("localhost") || host.endsWith(".localhost") ||
            host.equalsIgnoreCase("127.0.0.1") || host.equals("::1") || host.equals("[::1]")) {
            return true;
        }
        try {
            InetAddress[] addresses = InetAddress.getAllByName(host);
            for (InetAddress addr : addresses) {
                if (isPrivateOrLocalAddress(addr)) {
                    return true;
                }
            }
        } catch (Exception e) {
            // Host cannot be resolved yet
        }
        return false;
    }

    public static URLConnection openSecureConnection(URL initialUrl) throws IOException {
        return openSecureConnection(initialUrl, 5);
    }

    public static URLConnection openSecureConnection(URL initialUrl, int maxRedirects) throws IOException {
        URL currentUrl = initialUrl;
        boolean initialIsLocal = isLocalOrPrivateUrl(initialUrl);

        for (int redirectCount = 0; redirectCount <= maxRedirects; redirectCount++) {
            URLConnection connection = currentUrl.openConnection();
            if (!(connection instanceof HttpURLConnection)) {
                return connection;
            }

            HttpURLConnection httpConn = (HttpURLConnection) connection;
            httpConn.setInstanceFollowRedirects(false);
            httpConn.setConnectTimeout(15000);
            httpConn.setReadTimeout(30000);

            int responseCode = httpConn.getResponseCode();
            if (responseCode == HttpURLConnection.HTTP_MOVED_PERM ||
                responseCode == HttpURLConnection.HTTP_MOVED_TEMP ||
                responseCode == HttpURLConnection.HTTP_SEE_OTHER ||
                responseCode == 307 ||
                responseCode == 308) {

                String location = httpConn.getHeaderField("Location");
                if (location == null || location.trim().isEmpty()) {
                    httpConn.disconnect();
                    throw new IOException("Redirect status " + responseCode + " received without Location header for URL: " + currentUrl);
                }

                URL targetUrl;
                try {
                    targetUrl = new URL(currentUrl, location);
                } catch (MalformedURLException e) {
                    httpConn.disconnect();
                    throw new IOException("Invalid redirect Location: " + location + " from URL: " + currentUrl, e);
                }

                // Disallow scheme downgrade (https -> http)
                if ("https".equalsIgnoreCase(currentUrl.getProtocol()) && "http".equalsIgnoreCase(targetUrl.getProtocol())) {
                    httpConn.disconnect();
                    throw new IOException("HTTPS to HTTP redirect blocked: " + currentUrl + " -> " + targetUrl);
                }

                // Check protocol
                String protocol = targetUrl.getProtocol().toLowerCase();
                if (!protocol.equals("http") && !protocol.equals("https")) {
                    httpConn.disconnect();
                    throw new IOException("Unsupported redirect protocol: " + protocol);
                }

                // Validate destination host / address
                boolean targetIsLocal = isLocalOrPrivateUrl(targetUrl);
                if (!initialIsLocal && targetIsLocal) {
                    httpConn.disconnect();
                    throw new IOException("Redirect to local/private address blocked: " + targetUrl + " from " + currentUrl);
                }
                if (initialIsLocal && targetIsLocal) {
                    // When initial is local, redirect must be same host and port
                    boolean sameHost = targetUrl.getHost().equalsIgnoreCase(currentUrl.getHost());
                    int port1 = currentUrl.getPort() != -1 ? currentUrl.getPort() : currentUrl.getDefaultPort();
                    int port2 = targetUrl.getPort() != -1 ? targetUrl.getPort() : targetUrl.getDefaultPort();
                    if (!sameHost || port1 != port2) {
                        httpConn.disconnect();
                        throw new IOException("Cross-origin local redirect blocked: " + targetUrl + " from " + currentUrl);
                    }
                }

                httpConn.disconnect();
                currentUrl = targetUrl;
                continue;
            }

            if (responseCode == HttpURLConnection.HTTP_OK) {
                return httpConn;
            } else {
                httpConn.disconnect();
                throw new IOException("HTTP request failed with status code " + responseCode + " for URL: " + currentUrl);
            }
        }

        throw new IOException("Too many redirects (exceeded " + maxRedirects + ") for URL: " + initialUrl);
    }

    public SortedSet<RepoFile> getFiles() throws IOException, SAXException, ParserConfigurationException {
        final SortedSet<RepoFile> ret = new TreeSet<RepoFile>();
        final RepoFile repomd = new RepoFile("repodata/repomd.xml");
        final File repomdFile = repomd.download();
        ret.add(repomd);

        DocumentBuilderFactory dbf = createSecureDocumentBuilderFactory();
        final Document doc = dbf.newDocumentBuilder().parse(repomdFile);
        final NodeList locationElements = doc.getElementsByTagName("location");
        RepoFile fileList = null;

        for (int i = 0; i < locationElements.getLength(); ++i) {
            final Node locationElement = locationElements.item(i);
            final NamedNodeMap attrs = locationElement.getAttributes();
            if (null == attrs) {
                continue;
            }
            final Node href = attrs.getNamedItem("href");
            final RepoFile thisEntry = new RepoFile(href.getNodeValue());
            ret.add(thisEntry);
            if (href.getNodeValue().endsWith("-primary.xml.gz")) {
                fileList = thisEntry;
            }
        }
        if (null == fileList) {
            throw new IOException("Can't determine file list");
        }
        try (GZIPInputStream fileListXmlStream = new GZIPInputStream(new FileInputStream(fileList.download()))) {
            final Document primaryXmlDoc = dbf.newDocumentBuilder().parse(fileListXmlStream);
            final NodeList children = primaryXmlDoc.getElementsByTagName("location");
            for (int i = 0; i < children.getLength(); ++i) {
                final Node child = children.item(i);
                final Node childHref = child.getAttributes().getNamedItem("href");
                if (null != childHref) {
                    ret.add(new RepoFile(childHref.getNodeValue()));
                }
            }
        }
        return ret;
    }
    public void saveToZip(final File _dest) throws FileNotFoundException, IOException, SAXException, ParserConfigurationException {
        final SortedSet<RepoFile> files = getFiles();
        int numFiles = files.size();
        int numFilesWritten = 0;
        fireFilesWritten(numFilesWritten, numFiles);
        // Submit downloads in parallel
        java.util.List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
        for (final RepoFile f : files) {
            futures.add(m_downloadThreads.submit(new Runnable() {
                public void run() {
                    f.preDownload();
                }
            }));
        }
        // Wait for all downloads to finish
        for (java.util.concurrent.Future<?> future : futures) {
            try { future.get(); } catch (Exception e) { throw new IOException(e); }
        }
        try (ZipOutputStream out = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(_dest), 1024 * 1024 * 32))) {
            for (final RepoFile f : files) {
                ZipEntry ze = new ZipEntry(f.getRelativeName());
                out.putNextEntry(ze);
                try (FileInputStream fis = new FileInputStream(f.download())) {
                    final byte[] buf = new byte[5 * 1024 * 1024];
                    int bytesRead;
                    while ((bytesRead = fis.read(buf)) > 0) {
                        out.write(buf, 0, bytesRead);
                    }
                    f.cleanup();
                    numFilesWritten++;
                    fireFileWritten(f);
                    fireFilesWritten(numFilesWritten, numFiles);
                }
            }
        }
    }

    public static void saveMultipleToZip(List<RepoDownloader> downloaders, List<String> repoIds, File destZip) throws IOException, SAXException, javax.xml.parsers.ParserConfigurationException {
        if (downloaders.size() != repoIds.size()) throw new IllegalArgumentException("downloaders and repoIds must be same size");
        try (ZipOutputStream combinedZip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(destZip), 1024 * 1024 * 32))) {
            for (int i = 0; i < downloaders.size(); i++) {
                RepoDownloader dl = downloaders.get(i);
                // Use last segment of URL path as folder name
                String repoFolder = "repo" + (i+1); // fallback
                try {
                    String urlStr = dl.getUrl();
                    if (urlStr != null && !urlStr.isEmpty()) {
                        java.net.URL urlObj = new java.net.URL(urlStr);
                        String path = urlObj.getPath();
                        if (path != null && !path.isEmpty()) {
                            String[] segments = path.split("/");
                            for (int j = segments.length - 1; j >= 0; j--) {
                                if (!segments[j].isEmpty()) {
                                    repoFolder = segments[j];
                                    break;
                                }
                            }
                        }
                    }
                } catch (Exception ex) {
                    // fallback to default repoFolder
                }
                SortedSet<RepoFile> files = dl.getFiles();
                // Multithreaded download for each downloader
                java.util.List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
                for (RepoFile f : files) {
                    futures.add(dl.m_downloadThreads.submit(new Runnable() {
                        public void run() {
                            f.preDownload();
                        }
                    }));
                }
                for (java.util.concurrent.Future<?> future : futures) {
                    try { future.get(); } catch (Exception e) { throw new IOException(e); }
                }
                for (RepoFile f : files) {
                    File localFile = f.download();
                    String entryName = repoFolder + "/" + f.getRelativeName();
                    combinedZip.putNextEntry(new ZipEntry(entryName));
                    try (FileInputStream fis = new FileInputStream(localFile)) {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = fis.read(buf)) > 0) {
                            combinedZip.write(buf, 0, n);
                        }
                    }
                    combinedZip.closeEntry();
                    f.cleanup();
                }
            }
        }
    }

    public static void unzip(Path zip, Path dest) throws IOException {
        // Create a subfolder named after the zip file (without extension)
        String zipBaseName = zip.getFileName().toString().replaceFirst("\\.zip$", "");
        Path extractDir = dest.resolve(zipBaseName);
        Files.createDirectories(extractDir);
        try (java.util.zip.ZipInputStream zis =
                 new java.util.zip.ZipInputStream(Files.newInputStream(zip))) {
            java.util.zip.ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                Path out = extractDir.resolve(e.getName()).normalize();
                if (!out.startsWith(extractDir)) throw new IOException("Zip path invalid!");
                if (e.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    Files.copy(zis, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
