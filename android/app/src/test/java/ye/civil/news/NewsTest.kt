package ye.civil.news

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test
import ye.civil.news.data.secureUrl
import ye.civil.news.domain.indexed
import ye.civil.news.ui.contains

class NewsTest {
    @Test fun indexesArabicWithoutDiacriticsOrAlefVariants() {
        assertEquals("امانه العاصمه", indexed("أمانةُ العَاصِمَةِ"))
        assertEquals("مارب 2026", indexed("مأرب: 2026"))
    }
    @Test fun acceptsOnlyHttpsSourceLinksWithoutCredentials() {
        assertTrue(secureUrl("https://example.org/news"))
        assertFalse(secureUrl("http://example.org/news"))
        assertFalse(secureUrl("https://person:secret@example.org/news"))
        assertFalse(secureUrl("yemencivilnews://article/abc"))
    }
    @Test fun detectsTapsInsideMapPolygon() {
        val polygon = listOf(listOf(0f,0f), listOf(2f,0f), listOf(2f,2f), listOf(0f,2f), listOf(0f,0f))
        assertTrue(contains(polygon, Offset(1f,1f)))
        assertFalse(contains(polygon, Offset(3f,1f)))
    }
}
