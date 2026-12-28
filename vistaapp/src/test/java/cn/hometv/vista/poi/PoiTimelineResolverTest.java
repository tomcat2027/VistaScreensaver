package cn.hometv.vista.poi;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import cn.hometv.vista.data.VistaCatalog;
import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.data.VistaClip;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class PoiTimelineResolverTest {

    private static final String SAMPLE_POI_JSON = "{"
            + "\"version\": 1,"
            + "\"clips\": {"
            + "  \"CLIP-MILESTONES\": ["
            + "    {\"timeSec\": 10, \"title\": \"维多利亚港\", \"subtitle\": \"暮色初降，两岸楼宇次第亮灯\"},"
            + "    {\"timeSec\": 60, \"title\": \"中环天际线\", \"subtitle\": \"玻璃幕墙映出金色余晖\"},"
            + "    {\"timeSec\": 120, \"title\": \"九龙半岛\", \"subtitle\": \"夜航渡轮划过海面\"}"
            + "  ]"
            + "}"
            + "}";

    @Test
    public void resolvesCorrectMilestoneForPositionMs() {
        PoiDictionary dictionary = PoiDictionary.parseJson(SAMPLE_POI_JSON);
        PoiTimelineResolver resolver = new PoiTimelineResolver(dictionary);
        VistaClip clip = sampleClip("CLIP-MILESTONES", VistaCategory.CITY, "香港维港", "Victoria Harbour");

        // Before first marker (timeSec = 10): falls back to clip title
        PoiCaption beforeFirst = resolver.resolve(clip, 5_000L, PoiLang.ZH);
        assertEquals("香港维港", beforeFirst.title);
        assertFalse(beforeFirst.isEmpty());

        // Exact boundary at 10s
        PoiCaption atFirst = resolver.resolve(clip, 10_000L, PoiLang.ZH);
        assertEquals("维多利亚港", atFirst.title);
        assertEquals("暮色初降，两岸楼宇次第亮灯", atFirst.subtitle);

        // Mid-segment between 10s and 60s
        PoiCaption midFirst = resolver.resolve(clip, 45_500L, PoiLang.ZH);
        assertEquals("维多利亚港", midFirst.title);
        assertEquals("暮色初降，两岸楼宇次第亮灯", midFirst.subtitle);

        // Exact boundary at 60s
        PoiCaption atSecond = resolver.resolve(clip, 60_000L, PoiLang.ZH);
        assertEquals("中环天际线", atSecond.title);
        assertEquals("玻璃幕墙映出金色余晖", atSecond.subtitle);

        // After last marker (120s)
        PoiCaption afterLast = resolver.resolve(clip, 300_000L, PoiLang.ZH);
        assertEquals("九龙半岛", afterLast.title);
        assertEquals("夜航渡轮划过海面", afterLast.subtitle);
    }

    @Test
    public void fallsBackToClipTitleWhenClipHasNoPoiEntries() {
        PoiTimelineResolver resolver = new PoiTimelineResolver(PoiDictionary.EMPTY);

        VistaClip zhClip = sampleClip("UNMAPPED-1", VistaCategory.LANDSCAPE, "喀纳斯秋色", "Kanas Autumn");
        PoiCaption zhCaption = resolver.resolve(zhClip, 15_000L, PoiLang.ZH);
        assertEquals("喀纳斯秋色", zhCaption.title);
        assertFalse(zhCaption.subtitle.isEmpty());

        VistaClip enOnlyClip = sampleClip("UNMAPPED-2", VistaCategory.OCEAN, "", "Pacific Swell");
        PoiCaption enFallback = resolver.resolve(enOnlyClip, 15_000L, PoiLang.ZH);
        assertEquals("Pacific Swell", enFallback.title);

        VistaClip categoryOnlyClip = sampleClip("UNMAPPED-3", VistaCategory.UNDERWATER, "", "");
        PoiCaption catFallback = resolver.resolve(categoryOnlyClip, 0L, PoiLang.ZH);
        assertFalse(catFallback.title.isEmpty());
        assertEquals("", catFallback.subtitle);
    }

    @Test
    public void respectsLanguageModesZhEnOff() {
        PoiDictionary dictionary = PoiDictionary.parseJson(SAMPLE_POI_JSON);
        PoiTimelineResolver resolver = new PoiTimelineResolver(dictionary);
        VistaClip clip = sampleClip("CLIP-MILESTONES", VistaCategory.CITY, "香港维港", "Victoria Harbour");

        PoiCaption zh = resolver.resolve(clip, 15_000L, PoiLang.ZH);
        assertEquals("维多利亚港", zh.title);
        assertEquals("暮色初降，两岸楼宇次第亮灯", zh.subtitle);

        PoiCaption en = resolver.resolve(clip, 15_000L, PoiLang.EN);
        assertEquals("Victoria Harbour", en.title);

        PoiCaption off = resolver.resolve(clip, 15_000L, PoiLang.OFF);
        assertTrue(off.isEmpty());
        assertEquals("", off.title);
        assertEquals("", off.subtitle);

        assertEquals(PoiLang.ZH, PoiLang.fromCode("zh"));
        assertEquals(PoiLang.EN, PoiLang.fromCode("EN"));
        assertEquals(PoiLang.OFF, PoiLang.fromCode("off"));
        assertEquals(PoiLang.ZH, PoiLang.fromCode("unknown"));
        assertEquals(PoiLang.ZH, PoiLang.fromCode(null));
    }

    @Test
    public void bundledZhCnPoiParsesAndCoversAllCatalogClips() throws IOException {
        String catalogJson = readAssetText(VistaCatalog.BUNDLED_ASSET_PATH);
        VistaCatalog catalog = VistaCatalog.parseJson(catalogJson);
        assertFalse(catalog.clips().isEmpty());

        String poiJson = readAssetText(PoiDictionary.BUNDLED_ZH_CN_ASSET_PATH);
        PoiDictionary dictionary = PoiDictionary.parseJson(poiJson);
        PoiTimelineResolver resolver = new PoiTimelineResolver(dictionary);

        for (VistaClip clip : catalog.clips()) {
            List<PoiEntry> entries = dictionary.entriesFor(clip.id);
            assertFalse("Missing POI entries for clip " + clip.id + " (" + clip.titleZh + ")",
                    entries.isEmpty());
            assertEquals("First POI entry should start at timeSec=0 for " + clip.id,
                    0, entries.get(0).timeSec);
            int prevTime = -1;
            for (PoiEntry entry : entries) {
                assertTrue("POI entries must be strictly ascending for " + clip.id,
                        entry.timeSec > prevTime);
                assertFalse("Empty POI title for " + clip.id, entry.title.isEmpty());
                assertFalse("Empty POI subtitle for " + clip.id, entry.subtitle.isEmpty());
                prevTime = entry.timeSec;
            }
            PoiCaption startCaption = resolver.resolve(clip, 0L, PoiLang.ZH);
            assertEquals(entries.get(0).title, startCaption.title);
            assertEquals(entries.get(0).subtitle, startCaption.subtitle);
        }
    }

    private static VistaClip sampleClip(
            String id, VistaCategory category, String titleZh, String titleEn) {
        return new VistaClip(
                id,
                id,
                category,
                titleZh,
                titleEn,
                "https://sylvan.apple.com/Aerials/demo_hdr.mov",
                "https://sylvan.apple.com/Aerials/demo_sdr.mov",
                "https://sylvan.apple.com/Aerials/demo_2k.mov",
                180,
                100_000_000L);
    }

    private static String readAssetText(String relativeAssetPath) throws IOException {
        File direct = new File("src/main/assets/" + relativeAssetPath);
        File fromRoot = new File("vistaapp/src/main/assets/" + relativeAssetPath);
        File target = direct.exists() ? direct : fromRoot;
        byte[] bytes = Files.readAllBytes(target.toPath());
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
