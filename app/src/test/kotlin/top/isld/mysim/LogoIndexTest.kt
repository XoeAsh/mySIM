package top.isld.mysim

import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*

class LogoIndexTest {
    private val assets = File("src/main/assets")
    private val presets = File(assets, "operator_logos.tsv").useLines { LogoIndex.read(it) }

    @Test fun validPresetAssets() {
        val dir = File(assets, "operator_logos")
        assertTrue(presets.isNotEmpty())
        assertEquals(presets.size, presets.distinctBy { it.file }.size)
        assertEquals(dir.list()!!.toSet(), presets.map { it.file }.toSet())
        for (item in presets) {
            val file = File(dir, item.file)
            val image = assertNotNull(ImageIO.read(file), item.file)
            assertTrue(image.width in 1..144 && image.height in 1..144, item.file)
            assertTrue(file.length() <= 60000, item.file)
        }
    }

    @Test fun localizedSearchAndAliases() {
        fun find(q: String) = LogoIndex.search(presets, q, "", "")
        assertEquals("us_t_mobile.jpg", find("T-Mobile").single { "US" in it.regions && it.name == "T-Mobile" }.file)
        assertEquals("中国移动", find("CMCC").first().name)
        assertEquals("中国移动", find("中国移动").first().name)
        assertTrue(find("香港").any { it.name == "Club SIM" })
        assertTrue(find("香港移动").any { it.name == "中国移动香港" })
        assertTrue(find("CMHK").any { it.name == "中国移动香港" })
        assertTrue(find("英国 Vodafone").any { "GB" in it.regions })
        assertTrue(find("us AT&T").any { "US" in it.regions })
        assertTrue(find("斯洛伐克").none { it.file.startsWith("sk_orange_slovakia") })
        assertEquals("giffgaff", LogoIndex.search(presets, "", "GB", "giffgaff").first().name)
        assertTrue(find("not-a-real-operator").isEmpty())
    }
}
