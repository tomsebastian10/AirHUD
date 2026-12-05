/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.ar;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/**
 * Discovers renderable local PDF documents and image files (.png, .jpg, .jpeg, .gif, .bmp)
 * from the configured directory (or ./docs, ~/Documents, ~/Downloads, ~/Pictures) and renders
 * pages/images asynchronously into an LRU BufferedImage texture cache without blocking the UI thread.
 */
public final class SpatialDocumentRenderer {
    public enum ItemKind {
        PDF, IMAGE, TEXT
    }

    public record MediaItem(
            String itemId,
            Path filePath,
            ItemKind kind,
            String displayName,
            String extension
    ) {
    }

    public record PageSnapshot(
            String itemId,
            String documentName,
            ItemKind kind,
            int itemIndex,
            int itemCount,
            int pageIndex,
            int totalPages,
            BufferedImage texture
    ) {
    }

    public record ChainTarget(
            String itemId,
            String documentName,
            int pageIndex,
            int totalPages,
            boolean switchedDocument
    ) {
    }

    private static final float RENDER_DPI = 118f;
    private static final int MAX_CACHE_TEXTURES = 18;
    private static final int MAX_IMAGE_DIM = 1440;
    private static final int MAX_ITEMS = 12;
    private static final int TEXT_LINES_PER_PAGE = 20;
    private static final int TEXT_WRAP_COLS = 74;
    private static final Font TEXT_CARD_FONT = new Font("Monospaced", Font.PLAIN, 14);
    private static final Font TEXT_CARD_HEADER_FONT = new Font("Monospaced", Font.BOLD, 13);

    private final List<MediaItem> items = new ArrayList<>();
    private final Map<String, Integer> itemIndexById = new HashMap<>();
    private final Map<String, Integer> currentPageByItemId = new HashMap<>();
    private final Map<Path, Integer> pageCounts = Collections.synchronizedMap(new HashMap<>());
    private final Map<String, BufferedImage> textureCache = Collections.synchronizedMap(
            new LinkedHashMap<>(24, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, BufferedImage> eldest) {
                    return size() > MAX_CACHE_TEXTURES;
                }
            }
    );
    private final Set<String> inFlightKeys = Collections.synchronizedSet(new HashSet<>());
    private final AtomicBoolean dirtyFlag = new AtomicBoolean(false);
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "airhud-media-renderer");
        t.setDaemon(true);
        return t;
    });

    private String activeItemId = null;
    private Path cachedOpenPdfPath = null;
    private PDDocument cachedPdfDocument = null;
    private PDFRenderer cachedPdfRenderer = null;

    static {
        ImageIO.setUseCache(false);
    }

    public SpatialDocumentRenderer() {
        this(resolveExplicitDirectory());
    }

    /**
     * When configuredDir is non-null, scans strictly that directory (gracefully empty if missing).
     * When null, scans default local folders (./docs, ~/Documents, ~/Downloads, ~/Pictures).
     */
    public SpatialDocumentRenderer(Path configuredDir) {
        if (configuredDir != null) {
            scanSingleDirectory(configuredDir);
        } else {
            scanDefaultDirectories();
        }
        if (!items.isEmpty()) {
            activeItemId = items.get(0).itemId();
            int prefetchCount = Math.min(items.size(), 5);
            for (int i = 0; i < prefetchCount; i++) {
                requestRenderAsync(items.get(i), 0);
            }
            prefetchPdfMetadataAsync();
        }
    }

    private void prefetchPdfMetadataAsync() {
        if (executor.isShutdown()) {
            return;
        }
        executor.submit(() -> {
            for (MediaItem item : getItems()) {
                if (item.kind() == ItemKind.PDF && !pageCounts.containsKey(item.filePath())) {
                    readPdfPageCount(item.filePath());
                } else if (item.kind() == ItemKind.TEXT && !pageCounts.containsKey(item.filePath())) {
                    pageCounts.put(item.filePath(), loadWrappedTextLines(item.filePath()).size() / TEXT_LINES_PER_PAGE + 1);
                }
            }
        });
    }

    private static Path resolveExplicitDirectory() {
        String prop = System.getProperty("airhud.docs.dir");
        if (prop != null && !prop.isBlank()) {
            return Path.of(prop.trim());
        }
        String env = System.getenv("AIRHUD_DOCS_DIR");
        if (env != null && !env.isBlank()) {
            return Path.of(env.trim());
        }
        return null;
    }

    private void scanDefaultDirectories() {
        String home = System.getProperty("user.home", ".");
        List<Path> dirs = List.of(
                Path.of("docs"),
                Path.of(home, "Documents"),
                Path.of(home, "Downloads"),
                Path.of(home, "Pictures")
        );
        Set<Path> seen = new HashSet<>();
        for (Path dir : dirs) {
            collectRenderableFiles(dir, seen);
            if (items.size() >= MAX_ITEMS) {
                break;
            }
        }
    }

    private void scanSingleDirectory(Path dir) {
        Set<Path> seen = new HashSet<>();
        collectRenderableFiles(dir, seen);
    }

    private void collectRenderableFiles(Path dir, Set<Path> seen) {
        if (dir == null || !Files.isDirectory(dir)) {
            return;
        }
        try (var stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> classifyKind(p) != null)
                    .sorted((a, b) -> a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString()))
                    .forEach(p -> {
                        if (items.size() >= MAX_ITEMS) {
                            return;
                        }
                        Path abs = p.toAbsolutePath().normalize();
                        if (!seen.add(abs)) {
                            return;
                        }
                        ItemKind kind = classifyKind(abs);
                        if (kind == null) {
                            return;
                        }
                        String fileName = abs.getFileName().toString();
                        int dot = fileName.lastIndexOf('.');
                        String ext = dot >= 0 ? fileName.substring(dot + 1).toUpperCase(Locale.ROOT) : "";
                        String id = Integer.toHexString(abs.toString().hashCode()) + "_" + sanitizeId(fileName);
                        MediaItem item = new MediaItem(id, abs, kind, fileName, ext);
                        itemIndexById.put(id, items.size());
                        items.add(item);
                        currentPageByItemId.put(id, 0);
                    });
        } catch (IOException ignored) {
            // Gracefully ignore unreadable folders
        }
    }

    private static String sanitizeId(String name) {
        String clean = name.replaceAll("[^a-zA-Z0-9._-]", "_");
        return clean.length() > 24 ? clean.substring(0, 24) : clean;
    }

    private static ItemKind classifyKind(Path p) {
        String lower = p.getFileName().toString().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf")) {
            return ItemKind.PDF;
        }
        if (lower.endsWith(".png")
                || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg")
                || lower.endsWith(".gif")
                || lower.endsWith(".bmp")) {
            return ItemKind.IMAGE;
        }
        if (lower.endsWith(".txt")
                || lower.endsWith(".md")
                || lower.endsWith(".csv")
                || lower.endsWith(".log")) {
            return ItemKind.TEXT;
        }
        return null;
    }

    public synchronized boolean hasDocuments() {
        return !items.isEmpty();
    }

    public synchronized int getDocumentCount() {
        return items.size();
    }

    public synchronized List<MediaItem> getItems() {
        return List.copyOf(items);
    }

    public synchronized MediaItem getItem(String itemId) {
        Integer idx = itemIndexById.get(itemId);
        return idx != null ? items.get(idx) : null;
    }

    public synchronized String getActiveItemId() {
        return activeItemId;
    }

    public synchronized void setActiveItemId(String itemId) {
        if (itemId != null && itemIndexById.containsKey(itemId)) {
            this.activeItemId = itemId;
            MediaItem item = getItem(itemId);
            int page = currentPageByItemId.getOrDefault(itemId, 0);
            if (item != null) {
                requestRenderAsync(item, page);
            }
        }
    }

    public synchronized String getAdjacentItemId(String baseItemId, int stepDir) {
        if (items.isEmpty()) {
            return null;
        }
        Integer idxObj = baseItemId != null ? itemIndexById.get(baseItemId) : null;
        int idx = idxObj != null ? idxObj : 0;
        int next = (idx + stepDir + items.size()) % items.size();
        return items.get(next).itemId();
    }

    /**
     * Chains cleanly across the ordered list of loaded PDFs (or all media items when viewing images):
     * - dir > 0: advances to next PDF (wrapping to first) and opens page 0.
     * - dir < 0: moves to previous PDF (wrapping to last) and opens its final page (pageCount - 1).
     */
    public synchronized ChainTarget chainToAdjacentMedia(String currentItemId, int dir) {
        if (items.isEmpty()) {
            return null;
        }
        MediaItem current = getItem(currentItemId);
        List<MediaItem> pool = new ArrayList<>();
        if (current != null && current.kind() == ItemKind.PDF) {
            for (MediaItem m : items) {
                if (m.kind() == ItemKind.PDF) {
                    pool.add(m);
                }
            }
        }
        if (pool.isEmpty()) {
            pool.addAll(items);
        }

        int curIdx = 0;
        for (int i = 0; i < pool.size(); i++) {
            if (pool.get(i).itemId().equals(currentItemId)) {
                curIdx = i;
                break;
            }
        }

        int step = dir >= 0 ? 1 : -1;
        int nextIdx = (curIdx + step + pool.size()) % pool.size();
        MediaItem target = pool.get(nextIdx);
        int totalPages = switch (target.kind()) {
            case PDF -> ensurePdfPageCount(target.filePath());
            case TEXT -> ensureTextPageCount(target.filePath());
            case IMAGE -> 1;
        };
        int targetPage = step > 0 ? 0 : Math.max(0, totalPages - 1);

        currentPageByItemId.put(target.itemId(), targetPage);
        this.activeItemId = target.itemId();
        requestRenderAsync(target, targetPage);
        if ((target.kind() == ItemKind.PDF || target.kind() == ItemKind.TEXT) && totalPages > 1) {
            int neighbor = step > 0 ? Math.min(totalPages - 1, 1) : Math.max(0, targetPage - 1);
            if (neighbor != targetPage) {
                requestRenderAsync(target, neighbor);
            }
        }
        dirtyFlag.set(true);
        boolean switched = !target.itemId().equals(currentItemId);
        return new ChainTarget(target.itemId(), target.displayName(), targetPage, totalPages, switched);
    }

    private int ensurePdfPageCount(Path file) {
        Integer known = pageCounts.get(file);
        if (known != null && known > 0) {
            return known;
        }
        return readPdfPageCount(file);
    }

    private int readPdfPageCount(Path file) {
        try (PDDocument doc = Loader.loadPDF(file.toFile())) {
            int n = Math.max(1, doc.getNumberOfPages());
            pageCounts.put(file, n);
            return n;
        } catch (IOException ex) {
            return 1;
        }
    }

    public synchronized boolean nextPage(String itemId) {
        MediaItem item = getItem(itemId);
        if (item == null || item.kind() == ItemKind.IMAGE) {
            return false;
        }
        int cur = currentPageByItemId.getOrDefault(itemId, 0);
        int total = pageCounts.getOrDefault(item.filePath(), 1);
        if (cur + 1 < total) {
            int next = cur + 1;
            currentPageByItemId.put(itemId, next);
            requestRenderAsync(item, next);
            if (next + 1 < total) {
                requestRenderAsync(item, next + 1);
            }
            dirtyFlag.set(true);
            return true;
        }
        return false;
    }

    public synchronized boolean prevPage(String itemId) {
        MediaItem item = getItem(itemId);
        if (item == null || item.kind() == ItemKind.IMAGE) {
            return false;
        }
        int cur = currentPageByItemId.getOrDefault(itemId, 0);
        if (cur > 0) {
            int prev = cur - 1;
            currentPageByItemId.put(itemId, prev);
            requestRenderAsync(item, prev);
            dirtyFlag.set(true);
            return true;
        }
        return false;
    }

    public synchronized int getCurrentPageIndex(String itemId) {
        return currentPageByItemId.getOrDefault(itemId, 0);
    }

    public synchronized int getTotalPages(String itemId) {
        MediaItem item = getItem(itemId);
        if (item == null) {
            return 0;
        }
        return item.kind() == ItemKind.IMAGE ? 1 : pageCounts.getOrDefault(item.filePath(), 1);
    }

    public PageSnapshot getSnapshot(String itemId) {
        MediaItem item;
        int idx;
        int count;
        int pageIdx;
        synchronized (this) {
            Integer found = itemId != null ? itemIndexById.get(itemId) : null;
            if (found == null) {
                return null;
            }
            idx = found;
            count = items.size();
            item = items.get(idx);
            pageIdx = currentPageByItemId.getOrDefault(item.itemId(), 0);
        }

        int total = item.kind() == ItemKind.IMAGE ? 1 : pageCounts.getOrDefault(item.filePath(), 1);
        String key = cacheKey(item.filePath(), pageIdx);
        BufferedImage tex = textureCache.get(key);
        if (tex == null) {
            requestRenderAsync(item, pageIdx);
        }
        return new PageSnapshot(
                item.itemId(),
                item.displayName(),
                item.kind(),
                idx,
                count,
                pageIdx,
                total,
                tex
        );
    }

    public PageSnapshot getPageSnapshot(int docOffset) {
        String id;
        synchronized (this) {
            if (items.isEmpty()) {
                return null;
            }
            int base = activeItemId != null && itemIndexById.containsKey(activeItemId)
                    ? itemIndexById.get(activeItemId)
                    : 0;
            int idx = (base + Math.max(0, docOffset)) % items.size();
            id = items.get(idx).itemId();
        }
        return getSnapshot(id);
    }

    public boolean consumeDirty() {
        return dirtyFlag.getAndSet(false);
    }

    private void requestRenderAsync(MediaItem item, int pageIdx) {
        if (item == null || executor.isShutdown()) {
            return;
        }
        String key = cacheKey(item.filePath(), pageIdx);
        if (textureCache.containsKey(key) || !inFlightKeys.add(key)) {
            return;
        }
        executor.submit(() -> {
            try {
                BufferedImage img = switch (item.kind()) {
                    case PDF -> renderPdfPageInternal(item.filePath(), pageIdx);
                    case TEXT -> renderTextPageInternal(item.filePath(), pageIdx);
                    case IMAGE -> loadImageInternal(item.filePath());
                };
                if (img != null) {
                    textureCache.put(key, img);
                    dirtyFlag.set(true);
                }
            } finally {
                inFlightKeys.remove(key);
            }
        });
    }

    private int ensureTextPageCount(Path file) {
        Integer known = pageCounts.get(file);
        if (known != null && known > 0) {
            return known;
        }
        int pages = Math.max(1, (loadWrappedTextLines(file).size() + TEXT_LINES_PER_PAGE - 1) / TEXT_LINES_PER_PAGE);
        pageCounts.put(file, pages);
        return pages;
    }

    private List<String> loadWrappedTextLines(Path file) {
        List<String> out = new ArrayList<>();
        try {
            List<String> raw = Files.readAllLines(file, StandardCharsets.UTF_8);
            int limit = Math.min(raw.size(), 600);
            for (int i = 0; i < limit; i++) {
                String ln = raw.get(i).replace("\t", "    ");
                if (ln.length() <= TEXT_WRAP_COLS) {
                    out.add(ln);
                } else {
                    int idx = 0;
                    while (idx < ln.length()) {
                        int end = Math.min(ln.length(), idx + TEXT_WRAP_COLS);
                        out.add(ln.substring(idx, end));
                        idx = end;
                    }
                }
            }
        } catch (IOException ex) {
            out.add("[Unable to read file: " + ex.getMessage() + "]");
        }
        if (out.isEmpty()) {
            out.add("(Empty file)");
        }
        return out;
    }

    private BufferedImage renderTextPageInternal(Path file, int requestedPage) {
        List<String> lines = loadWrappedTextLines(file);
        int totalPages = Math.max(1, (lines.size() + TEXT_LINES_PER_PAGE - 1) / TEXT_LINES_PER_PAGE);
        pageCounts.put(file, totalPages);
        int safePage = Math.max(0, Math.min(totalPages - 1, requestedPage));

        int w = 780;
        int h = 480;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        g2.setColor(new Color(12, 20, 36));
        g2.fillRect(0, 0, w, h);
        g2.setColor(new Color(30, 48, 82));
        g2.fillRect(0, 0, w, 34);
        g2.setFont(TEXT_CARD_HEADER_FONT);
        g2.setColor(new Color(56, 189, 248));
        g2.drawString(file.getFileName().toString() + "  —  Page " + (safePage + 1) + " / " + totalPages, 16, 22);

        g2.setFont(TEXT_CARD_FONT);
        int start = safePage * TEXT_LINES_PER_PAGE;
        int end = Math.min(lines.size(), start + TEXT_LINES_PER_PAGE);
        int y = 58;
        for (int i = start; i < end; i++) {
            String ln = lines.get(i);
            g2.setColor(new Color(94, 118, 152));
            g2.drawString(String.format("%3d", i + 1), 12, y);
            if (ln.startsWith("#")) {
                g2.setColor(new Color(52, 211, 153));
            } else {
                g2.setColor(new Color(226, 236, 250));
            }
            g2.drawString(ln, 48, y);
            y += 20;
        }
        g2.dispose();
        return img;
    }

    private BufferedImage loadImageInternal(Path file) {
        try {
            BufferedImage raw = ImageIO.read(file.toFile());
            if (raw == null) {
                return null;
            }
            pageCounts.put(file, 1);
            int w = raw.getWidth();
            int h = raw.getHeight();
            if (w <= MAX_IMAGE_DIM && h <= MAX_IMAGE_DIM) {
                return raw;
            }
            double scale = Math.min((double) MAX_IMAGE_DIM / w, (double) MAX_IMAGE_DIM / h);
            int nw = Math.max(1, (int) Math.round(w * scale));
            int nh = Math.max(1, (int) Math.round(h * scale));
            BufferedImage scaled = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
            Graphics2D g2 = scaled.createGraphics();
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.drawImage(raw, 0, 0, nw, nh, null);
            g2.dispose();
            return scaled;
        } catch (IOException ex) {
            System.err.printf("[Media] Failed to load image %s: %s%n", file.getFileName(), ex.getMessage());
            return null;
        }
    }

    private BufferedImage renderPdfPageInternal(Path file, int requestedPage) {
        try {
            if (!file.equals(cachedOpenPdfPath) || cachedPdfDocument == null || cachedPdfRenderer == null) {
                closeCachedDocument();
                cachedPdfDocument = Loader.loadPDF(file.toFile());
                cachedPdfRenderer = new PDFRenderer(cachedPdfDocument);
                cachedOpenPdfPath = file;
                pageCounts.put(file, cachedPdfDocument.getNumberOfPages());
            }
            int numPages = cachedPdfDocument.getNumberOfPages();
            pageCounts.put(file, numPages);
            if (numPages <= 0) {
                return null;
            }
            int safePage = Math.max(0, Math.min(numPages - 1, requestedPage));
            return cachedPdfRenderer.renderImageWithDPI(safePage, RENDER_DPI, ImageType.RGB);
        } catch (IOException ex) {
            System.err.printf("[PDF] Failed to render %s page %d: %s%n",
                    file.getFileName(), requestedPage + 1, ex.getMessage());
            closeCachedDocument();
            return null;
        }
    }

    private void closeCachedDocument() {
        if (cachedPdfDocument != null) {
            try {
                cachedPdfDocument.close();
            } catch (IOException ignored) {
                // Ignore close failure
            }
            cachedPdfDocument = null;
            cachedPdfRenderer = null;
            cachedOpenPdfPath = null;
        }
    }

    public void shutdown() {
        executor.shutdownNow();
        closeCachedDocument();
        textureCache.clear();
    }

    private static String cacheKey(Path file, int pageIdx) {
        return file.toAbsolutePath() + "#" + pageIdx;
    }
}
