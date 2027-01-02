package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.Map;
import java.util.TreeMap;

import javax.xml.parsers.DocumentBuilderFactory;

/** 兩個語系：手機是中文用中文，其他用英文；數字和規則兩邊相同，只有用語和單位不同。 */
public class LanguageTest {
    /** 正式程式的選法：系統挑了哪一份字串檔（裡面的 lang），用語就跟哪一份。 */
    @Test
    public void wordingFollowsTheStringFileTheSystemPicked() throws Exception {
        assertSame(Words.EN, Words.of(strings("values").get("lang")));
        assertSame(Words.ZH, Words.of(strings("values-zh").get("lang")));
        assertSame(Words.ZH, Words.of(strings("values-b+zh+Hant").get("lang")));
        assertSame(Words.EN, Words.of(null));
        assertSame(Words.EN, Words.of(""));
    }

    /**
     * Android 7 以上，繁體中文（zh-TW、zh-HK）不會用 values-zh，要有自己的 values-b+zh+Hant，
     * 否則整個畫面退回英文。兩份中文內容相同，而且每個字串都有。
     */
    @Test
    public void traditionalChineseHasItsOwnStringFile() throws Exception {
        Map<String, String> en = strings("values"), zh = strings("values-zh"), hant = strings("values-b+zh+Hant");
        assertEquals(zh, hant);
        assertEquals(en.keySet(), hant.keySet());
        // 清單（說明頁的各段）也一樣：兩份中文相同，英文每一份的項數相同
        Map<String, java.util.List<String>> enA = arrays("values"), zhA = arrays("values-zh"), hantA = arrays("values-b+zh+Hant");
        assertEquals(zhA, hantA);
        assertEquals(enA.keySet(), zhA.keySet());
        assertTrue(zhA.containsKey("help_flags"));
        for (String k : enA.keySet()) {
            assertEquals(k, enA.get(k).size(), zhA.get(k).size());
            // 說明頁用「|」把標題和說明分開：圖解和警示表格每一項都要有
            if (!k.equals("help_steps")) for (String item : zhA.get(k)) assertTrue(item, item.indexOf('|') > 0);
            if (!k.equals("help_steps")) for (String item : enA.get(k)) assertTrue(item, item.indexOf('|') > 0);
        }
        assertEquals("大戶輪動雷達", hant.get("app_name"));
        assertEquals("Whale Radar", en.get("app_name"));
    }

    private static Map<String, java.util.List<String>> arrays(String dir) throws Exception {
        File f = new File("src/main/res/" + dir + "/strings.xml");
        NodeList list = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).getElementsByTagName("string-array");
        Map<String, java.util.List<String>> out = new TreeMap<>();
        for (int i = 0; i < list.getLength(); i++) {
            org.w3c.dom.Element e = (org.w3c.dom.Element) list.item(i);
            java.util.List<String> items = new java.util.ArrayList<>();
            NodeList it = e.getElementsByTagName("item");
            for (int k = 0; k < it.getLength(); k++) items.add(it.item(k).getTextContent());
            out.put(e.getAttribute("name"), items);
        }
        return out;
    }

    private static Map<String, String> strings(String dir) throws Exception {
        File f = new File("src/main/res/" + dir + "/strings.xml");
        assertTrue(f.getAbsolutePath(), f.isFile());
        NodeList list = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).getElementsByTagName("string");
        Map<String, String> out = new TreeMap<>();
        for (int i = 0; i < list.getLength(); i++) {
            Element e = (Element) list.item(i);
            out.put(e.getAttribute("name"), e.getTextContent());
        }
        return out;
    }

    @Test
    public void englishAmountsUseThreeSignificantDigits() {
        assertEquals("$1.57M", Words.EN.money(1_565_579.36));
        assertEquals("$16.9M", Words.EN.money(16_915_415.45));
        assertEquals("$169M", Words.EN.money(169_154_154));
        assertEquals("$1.69B", Words.EN.money(1_691_541_545));
        assertEquals("$960K", Words.EN.money(960_000));
        assertEquals("$12.3K", Words.EN.money(12_345));
        assertEquals("$1.00K", Words.EN.money(1_000));
        assertEquals("$999", Words.EN.money(999.4));
        assertEquals("$0", Words.EN.money(0));
        assertEquals("-$2.00M", Words.EN.money(-2_000_000));
        // 進位後要換單位，不可以出現 $1000K
        assertEquals("$1.00M", Words.EN.money(999_600));
        assertEquals("$999K", Words.EN.money(999_400));
        assertEquals("$1.00B", Words.EN.money(999_600_000));
        assertEquals("$10.0M", Words.EN.money(9_996_000));
    }

    @Test
    public void theSameDataReadsInEnglish() {
        Fakes.World w = new Fakes.World();
        w.words = Words.EN;
        w.net.positions.put(Fakes.A, Fakes.state(
                Fakes.position("HYPE", "-10", "16915415.45", "null"), Fakes.position("BTC", "1", "900000", "null")));
        w.net.positions.put(Fakes.B, Fakes.state());
        w.update();
        Screen s = w.screen();
        assertEquals("10:00", s.read);
        assertEquals("Dec 26 ranking", s.rankDate);
        assertEquals("27/30", s.rankRest);
        assertEquals("name1", s.rows.get(0).name);
        assertEquals("#1 · Score 90", s.rows.get(0).sub);
        assertEquals("$16.9M", s.rows.get(0).value);
        assertEquals("Short HYPE, 1 more", s.rows.get(0).pill);
        assertEquals("None", s.rows.get(0).liq);
        assertEquals("No position", s.rows.get(1).value);
        assertEquals("", s.rows.get(1).pill);
        assertEquals("—", s.rows.get(1).liq);
    }

    @Test
    public void staleExpiredAndFailedReadInEnglish() {
        Fakes.World w = new Fakes.World();
        w.words = Words.EN;
        w.update();
        w.clock.advance(48 * 3_600_000L);
        w.net.offline = true;
        w.update();
        Screen s = w.screen();
        assertTrue(s.failed);
        assertEquals("Dec 26 10:00", s.read);
        assertEquals("Dec 26 ranking · expired", s.rankDate);
        assertTrue(s.rankDateRed);
        assertEquals("Stale Dec 26 10:00", s.rows.get(0).stale);
        assertEquals(Screen.Tone.OLD, s.rows.get(0).curveTone);
        assertEquals("Update failed", Words.EN.failed());
    }

    @Test
    public void anAccountThatWasNeverReadIsUnavailable() {
        Fakes.World w = new Fakes.World();
        w.words = Words.EN;
        w.net.positions.put(Fakes.A, "not json");
        w.update();
        assertEquals("Unavailable", w.screen().rows.get(0).value);
        assertEquals("", w.screen().rows.get(0).liq);
    }
}
