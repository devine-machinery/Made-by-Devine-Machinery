package devine.machinery.reverse
import org.junit.Test
import org.junit.Assert.*
class BinaryTest {
    @Test fun stringsAndHex() {
        val data=byteArrayOf(0)+"hello rustc".toByteArray()+byteArrayOf(0)
        assertTrue(Binary.contains(data,"rustc"))
        assertFalse(Binary.contains(data,"missing"))
        assertEquals(1,Binary.strings(data).size)
        assertTrue(Binary.hexDump(data).first().contains("68 65"))
    }
    @Test(expected=IllegalArgumentException::class) fun invalidElf(){Binary.elf(ByteArray(64))}
    @Test(expected=IllegalArgumentException::class) fun invalidXml(){Binary.axml(ByteArray(8))}
}
