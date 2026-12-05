/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.ar;

import com.airhud.ar.SpatialDocumentRenderer.ItemKind;
import com.airhud.ar.SpatialDocumentRenderer.MediaItem;
import com.airhud.ar.SpatialDocumentRenderer.PageSnapshot;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Registry of exclusively AR-renderable 3D spatial cards: local PDFs, images, paginated
 * text/markdown/csv/log files, a persistent Voice Notes card, and a live Camera/Bridge Feed card.
 */
public final class AppCardRegistry {
    public static final String EMPTY_CARD_ID = "empty:nodocs";
    public static final String NOTES_CARD_ID = "special:notes";
    public static final String CAMERA_CARD_ID = "special:camera";

    private static final Color PDF_ACCENT = new Color(248, 113, 113);
    private static final Color IMAGE_ACCENT = new Color(45, 212, 191);
    private static final Color TEXT_ACCENT = new Color(52, 211, 153);
    private static final Color NOTES_ACCENT = new Color(167, 139, 250);
    private static final Color CAMERA_ACCENT = new Color(56, 189, 248);
    private static final Color EMPTY_ACCENT = new Color(148, 163, 184);

    public enum CardKind {
        PDF, IMAGE, TEXT, NOTES, CAMERA, EMPTY
    }

    public static final class AppCard {
        public final String appId;
        public final String cardId;
        public final CardKind kind;
        public final boolean emptyState;
        public final boolean pdfItem;
        public String displayName;
        public String subtitle;
        public String iconGlyph;
        public Color accentColor;
        public BufferedImage previewTexture;
        public int pageIndex;
        public int totalPages = 1;

        // Smoothly animated 3D spatial pose (meters) & opacity
        public double curX;
        public double curY;
        public double curZ;
        public double curYaw;
        public double curW = 0.200;
        public double curH = 0.124;
        public float curOpacity = 1.0f;

        public double targetX;
        public double targetY;
        public double targetZ;
        public double targetYaw;
        public double targetW = 0.200;
        public double targetH = 0.124;
        public float targetOpacity = 1.0f;

        // User volumetric / zoom adjustments while focused
        public double offsetX = 0.0;
        public double offsetY = 0.0;
        public double offsetZ = 0.0;
        public double scale = 1.0;
        public double yawDelta = 0.0;
        public boolean zoomExpanded = false;

        public AppCard(
                String itemId,
                CardKind kind,
                String displayName,
                String subtitle,
                String iconGlyph,
                Color accentColor
        ) {
            this.appId = itemId;
            this.kind = kind;
            this.emptyState = kind == CardKind.EMPTY;
            this.pdfItem = kind == CardKind.PDF || kind == CardKind.TEXT;
            this.cardId = switch (kind) {
                case EMPTY -> EMPTY_CARD_ID;
                case NOTES -> NOTES_CARD_ID;
                case CAMERA -> CAMERA_CARD_ID;
                default -> "doc:" + itemId;
            };
            this.displayName = displayName;
            this.subtitle = subtitle;
            this.iconGlyph = iconGlyph;
            this.accentColor = accentColor;
        }

        public void resetTransform() {
            offsetX = 0.0;
            offsetY = 0.0;
            offsetZ = 0.0;
            scale = 1.0;
            yawDelta = 0.0;
            zoomExpanded = false;
        }
    }

    private final List<AppCard> cards = new ArrayList<>();
    private final Map<String, AppCard> byId = new LinkedHashMap<>();
    private String activeItemId = NOTES_CARD_ID;

    public AppCardRegistry() {
        syncAll(null, null, null);
    }

    public List<AppCard> getCards() {
        return cards;
    }

    public AppCard findByAppId(String itemId) {
        return itemId != null ? byId.get(itemId) : null;
    }

    public String getActiveAppId() {
        return activeItemId;
    }

    public void setActiveAppId(String itemId) {
        if (itemId != null && byId.containsKey(itemId)) {
            this.activeItemId = itemId;
        }
    }

    public void syncFromDocumentRenderer(SpatialDocumentRenderer docs) {
        syncAll(docs, null, null);
    }

    public void syncAll(
            SpatialDocumentRenderer docs,
            VoiceNotesStore notes,
            BufferedImage cameraFeed
    ) {
        boolean hasFiles = docs != null && docs.hasDocuments();
        List<MediaItem> fileItems = hasFiles ? docs.getItems() : List.of();

        List<String> desiredIds = new ArrayList<>();
        if (hasFiles) {
            for (MediaItem item : fileItems) {
                desiredIds.add(item.itemId());
            }
        } else {
            desiredIds.add(EMPTY_CARD_ID);
        }
        desiredIds.add(NOTES_CARD_ID);
        desiredIds.add(CAMERA_CARD_ID);

        boolean structureChanged = desiredIds.size() != cards.size();
        if (!structureChanged) {
            for (int i = 0; i < desiredIds.size(); i++) {
                if (!desiredIds.get(i).equals(cards.get(i).appId)) {
                    structureChanged = true;
                    break;
                }
            }
        }

        if (structureChanged) {
            Map<String, AppCard> previous = new LinkedHashMap<>(byId);
            cards.clear();
            byId.clear();

            if (hasFiles) {
                for (MediaItem item : fileItems) {
                    AppCard card = previous.get(item.itemId());
                    if (card == null) {
                        CardKind ck = switch (item.kind()) {
                            case PDF -> CardKind.PDF;
                            case TEXT -> CardKind.TEXT;
                            case IMAGE -> CardKind.IMAGE;
                        };
                        String glyph = switch (item.kind()) {
                            case PDF -> "PDF";
                            case TEXT -> "TXT";
                            case IMAGE -> "IMG";
                        };
                        Color accent = switch (item.kind()) {
                            case PDF -> PDF_ACCENT;
                            case TEXT -> TEXT_ACCENT;
                            case IMAGE -> IMAGE_ACCENT;
                        };
                        card = new AppCard(item.itemId(), ck, item.displayName(), glyph, glyph, accent);
                    }
                    cards.add(card);
                    byId.put(card.appId, card);
                }
            } else {
                AppCard empty = previous.getOrDefault(EMPTY_CARD_ID, new AppCard(
                        EMPTY_CARD_ID, CardKind.EMPTY, "No Local PDFs / Text / Images",
                        "Drop files in ./docs, ~/Documents, ~/Downloads or ~/Pictures", "NONE", EMPTY_ACCENT
                ));
                cards.add(empty);
                byId.put(EMPTY_CARD_ID, empty);
            }

            AppCard notesCard = previous.getOrDefault(NOTES_CARD_ID, new AppCard(
                    NOTES_CARD_ID, CardKind.NOTES, "Voice Notes",
                    "Saved Notes & Live STT", "NOTE", NOTES_ACCENT
            ));
            cards.add(notesCard);
            byId.put(NOTES_CARD_ID, notesCard);

            AppCard camCard = previous.getOrDefault(CAMERA_CARD_ID, new AppCard(
                    CAMERA_CARD_ID, CardKind.CAMERA, "Camera / Bridge Feed",
                    "Live Webcam Stream", "CAM", CAMERA_ACCENT
            ));
            cards.add(camCard);
            byId.put(CAMERA_CARD_ID, camCard);

            if (!byId.containsKey(activeItemId) && !cards.isEmpty()) {
                activeItemId = cards.get(0).appId;
            }
        }

        // Refresh dynamic textures & metadata
        if (hasFiles) {
            for (MediaItem item : fileItems) {
                AppCard card = byId.get(item.itemId());
                if (card == null) {
                    continue;
                }
                PageSnapshot snap = docs.getSnapshot(card.appId);
                if (snap != null) {
                    card.previewTexture = snap.texture();
                    card.pageIndex = snap.pageIndex();
                    card.totalPages = Math.max(1, snap.totalPages());
                    card.subtitle = (card.kind == CardKind.PDF || card.kind == CardKind.TEXT)
                            ? String.format("Page %d / %d", card.pageIndex + 1, card.totalPages)
                            : (card.iconGlyph + " Ready");
                }
            }
        }

        AppCard notesCard = byId.get(NOTES_CARD_ID);
        if (notesCard != null && notes != null) {
            notesCard.subtitle = notes.isDictationListening()
                    ? ("MIC LIVE • " + notes.getSttStatus())
                    : ("Saved: " + notes.getNotesFile().getFileName());
        }

        AppCard camCard = byId.get(CAMERA_CARD_ID);
        if (camCard != null) {
            camCard.previewTexture = cameraFeed;
            camCard.subtitle = cameraFeed != null ? "Live Mirrored Bridge Feed" : "Waiting for Bridge Camera";
        }
    }
}
