package cn.hometv.vista.data;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class VistaCatalogTest {

    @Test
    public void parsesBundledCatalogAndCoversAllFiveCategories() throws IOException {
        String json = readBundledCatalogJson();
        VistaCatalog catalog = VistaCatalog.parseJson(json);
        List<VistaClip> clips = catalog.clips();

        assertEquals(60, clips.size());

        Set<VistaCategory> seen = EnumSet.noneOf(VistaCategory.class);
        java.util.Map<VistaCategory, Integer> byCategory = new java.util.EnumMap<>(VistaCategory.class);
        int dayCount = 0;
        int nightCount = 0;
        for (VistaClip clip : clips) {
            assertFalse(clip.id.isEmpty());
            assertFalse(clip.shotId.isEmpty());
            assertNotNull(clip.category);
            assertNotNull(clip.timeOfDay);
            assertFalse(clip.titleZh.isEmpty());
            assertFalse(clip.titleEn.isEmpty());
            assertTrue(clip.durationSec > 0);
            assertTrue(clip.estimatedBytes > 0L);

            for (QualityTier tier : QualityTier.values()) {
                String url = clip.urlForTier(tier);
                assertNotNull("Missing URL for " + clip.shotId + " tier " + tier, url);
                assertTrue("Disallowed URL " + url, VistaCatalog.isAllowedUrl(url));
            }
            seen.add(clip.category);
            byCategory.put(clip.category, byCategory.getOrDefault(clip.category, 0) + 1);
            if (clip.timeOfDay == TimeOfDay.DAY) {
                dayCount++;
            } else if (clip.timeOfDay == TimeOfDay.NIGHT) {
                nightCount++;
            }
        }

        assertEquals(EnumSet.allOf(VistaCategory.class), seen);
        for (VistaCategory cat : VistaCategory.values()) {
            assertTrue("Category " + cat + " expected >= 10 clips, got " + byCategory.get(cat),
                    byCategory.get(cat) >= 10);
        }
        assertTrue("Expected >= 25 day clips, got " + dayCount, dayCount >= 25);
        assertTrue("Expected >= 10 night clips, got " + nightCount, nightCount >= 10);
    }

    @Test
    public void rejectsCleartextAndUntrustedHosts() {
        assertTrue(VistaCatalog.isAllowedUrl("https://sylvan.apple.com/Aerials/2x/Videos/demo.mov"));
        assertTrue(VistaCatalog.isAllowedUrl("https://SYLVAN.APPLE.COM/Aerials/2x/Videos/demo.mov"));

        assertFalse(VistaCatalog.isAllowedUrl(null));
        assertFalse(VistaCatalog.isAllowedUrl(""));
        assertFalse(VistaCatalog.isAllowedUrl("   "));
        assertFalse(VistaCatalog.isAllowedUrl("http://sylvan.apple.com/videos/demo.mov"));
        assertFalse(VistaCatalog.isAllowedUrl("https://evil.example/videos/demo.mov"));
        assertFalse(VistaCatalog.isAllowedUrl("https://cdn.sylvan.apple.com/videos/demo.mov"));
        assertFalse(VistaCatalog.isAllowedUrl("https://sylvan.apple.com.evil.example/demo.mov"));
        assertFalse(VistaCatalog.isAllowedUrl("https://sylvan.apple.com:8443/videos/demo.mov"));
        assertFalse(VistaCatalog.isAllowedUrl("https://sylvan.apple.com:443/videos/demo.mov"));
        assertFalse(VistaCatalog.isAllowedUrl("https://user@sylvan.apple.com/videos/demo.mov"));
        assertFalse(VistaCatalog.isAllowedUrl("https://sylvan.apple.com@evil.example/demo.mov"));
        assertFalse(VistaCatalog.isAllowedUrl("ftp://sylvan.apple.com/videos/demo.mov"));
        assertFalse(VistaCatalog.isAllowedUrl("https://sylvan.apple.com"));

        String mixedJson = "{"
                + "\"version\": 1,"
                + "\"clips\": ["
                + "  {"
                + "    \"id\": \"bad-http\","
                + "    \"shotId\": \"BAD_HTTP\","
                + "    \"category\": \"city\","
                + "    \"titleZh\": \"明文测试\","
                + "    \"titleEn\": \"Cleartext\","
                + "    \"url4kHdr\": \"http://sylvan.apple.com/videos/bad.mov\","
                + "    \"url4kSdr\": \"http://sylvan.apple.com/videos/bad_sdr.mov\","
                + "    \"url1080Sdr\": \"http://sylvan.apple.com/videos/bad_2k.mov\""
                + "  },"
                + "  {"
                + "    \"id\": \"bad-host\","
                + "    \"shotId\": \"BAD_HOST\","
                + "    \"category\": \"earth\","
                + "    \"titleZh\": \"恶意域名\","
                + "    \"titleEn\": \"Evil Host\","
                + "    \"url4kHdr\": \"https://evil.example/videos/bad.mov\""
                + "  },"
                + "  {"
                + "    \"id\": \"partial-valid\","
                + "    \"shotId\": \"PARTIAL\","
                + "    \"category\": \"ocean\","
                + "    \"titleZh\": \"部分有效\","
                + "    \"titleEn\": \"Partial\","
                + "    \"url4kHdr\": \"http://sylvan.apple.com/videos/bad.mov\","
                + "    \"url4kSdr\": \"https://evil.example/videos/bad.mov\","
                + "    \"url1080Sdr\": \"https://sylvan.apple.com/Aerials/ok_2k.mov\","
                + "    \"durationSec\": 120,"
                + "    \"estimatedBytes\": 1000000"
                + "  },"
                + "  {"
                + "    \"id\": \"\","
                + "    \"category\": \"unknown_cat\","
                + "    \"url4kHdr\": \"https://sylvan.apple.com/Aerials/bad_item.mov\""
                + "  }"
                + "]"
                + "}";

        VistaCatalog catalog = VistaCatalog.parseJson(mixedJson);
        assertEquals(1, catalog.clips().size());
        VistaClip partial = catalog.clips().get(0);
        assertEquals("partial-valid", partial.id);
        assertNull(partial.urlForTier(QualityTier.UHD_HDR));
        assertNull(partial.urlForTier(QualityTier.UHD_SDR));
        assertEquals("https://sylvan.apple.com/Aerials/ok_2k.mov", partial.urlForTier(QualityTier.FHD_SDR));

        assertTrue(VistaCatalog.parseJson(null).clips().isEmpty());
        assertTrue(VistaCatalog.parseJson("{not-valid-json").clips().isEmpty());
    }

    @Test
    public void filtersByEnabledCategoriesAndFallsBackIfEmpty() {
        String json = "{"
                + "\"clips\": ["
                + "  {\"id\":\"c1\",\"shotId\":\"S1\",\"category\":\"city\",\"url1080Sdr\":\"https://sylvan.apple.com/1.mov\"},"
                + "  {\"id\":\"e1\",\"shotId\":\"S2\",\"category\":\"earth\",\"url1080Sdr\":\"https://sylvan.apple.com/2.mov\"},"
                + "  {\"id\":\"o1\",\"shotId\":\"S3\",\"category\":\"ocean\",\"url1080Sdr\":\"https://sylvan.apple.com/3.mov\"}"
                + "]"
                + "}";
        VistaCatalog catalog = VistaCatalog.parseJson(json);

        List<VistaClip> filtered = catalog.clipsFor(EnumSet.of(VistaCategory.CITY, VistaCategory.EARTH));
        assertEquals(2, filtered.size());
        assertEquals(VistaCategory.CITY, filtered.get(0).category);
        assertEquals(VistaCategory.EARTH, filtered.get(1).category);

        assertEquals(3, catalog.clipsFor(EnumSet.noneOf(VistaCategory.class)).size());
        assertEquals(3, catalog.clipsFor(null).size());
        assertEquals(3, catalog.clipsFor(EnumSet.of(VistaCategory.UNDERWATER)).size());
    }

    private static String readBundledCatalogJson() throws IOException {
        File direct = new File("src/main/assets/" + VistaCatalog.BUNDLED_ASSET_PATH);
        File fromRoot = new File("vistaapp/src/main/assets/" + VistaCatalog.BUNDLED_ASSET_PATH);
        File target = direct.exists() ? direct : fromRoot;
        byte[] bytes = Files.readAllBytes(target.toPath());
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
