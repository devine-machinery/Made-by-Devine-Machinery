package devine.machinery.reverse

import java.nio.ByteBuffer
import java.nio.ByteOrder

object Binary {
    fun hex(v: Long) = "0x" + java.lang.Long.toUnsignedString(v, 16)
    fun strings(data: ByteArray, min: Int = 6, max: Int = 8000): List<String> {
        val result = ArrayList<String>()
        var start = 0
        for (i in 0..data.size) {
            if (i == data.size || (data[i].toInt() and 255) !in 32..126) {
                if (i - start >= min) {
                    result.add(hex(start.toLong()) + "  " + String(data, start, minOf(i-start, 2048), Charsets.US_ASCII))
                    if (result.size >= max) break
                }
                start = i + 1
            }
        }
        return result
    }
    fun contains(data: ByteArray, text: String): Boolean {
        val p = text.toByteArray(Charsets.UTF_8)
        if (p.isEmpty() || p.size > data.size) return false
        for (i in 0..data.size-p.size) {
            if (data[i] != p[0]) continue
            var k = 1
            while (k < p.size && data[i+k] == p[k]) k++
            if (k == p.size) return true
        }
        return false
    }
    fun hexDump(data: ByteArray, max: Int = 4096): List<String> =
        (0 until minOf(data.size, max) step 16).map { offset ->
            val bytes = data.copyOfRange(offset, minOf(offset+16, data.size))
            "%08x  ".format(offset) + bytes.joinToString(" ") { "%02x".format(it.toInt() and 255) }
        }

    fun elf(data: ByteArray): List<String> {
        require(data.size >= 52 && data[0] == 127.toByte() && String(data, 1, 3, Charsets.US_ASCII) == "ELF") { "Not ELF" }
        val wide = data[4].toInt() == 2
        require(data[4].toInt() in 1..2 && data[5].toInt() == 1) { "Unsupported ELF encoding" }
        require(!wide || data.size >= 64)
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        fun u16(p: Int) = b.getShort(p).toInt() and 65535
        fun u32(p: Int) = b.getInt(p).toLong() and 0xffffffffL
        fun word(p: Int) = if (wide) b.getLong(p) else u32(p)
        fun valid(o: Long, n: Long) = o >= 0 && n >= 0 && o <= data.size.toLong() && n <= data.size.toLong()-o
        fun str(o: Long, end: Long): String {
            if (!valid(o, 1) || o >= end) return ""
            var i = o.toInt()
            while (i < minOf(data.size.toLong(), end, o+4096).toInt() && data[i] != 0.toByte()) i++
            return String(data, o.toInt(), i-o.toInt(), Charsets.UTF_8)
        }
        val machine = u16(18)
        val out = mutableListOf("ELF" + if (wide) "64 • LE" else "32 • LE",
            "Machine: " + when(machine) { 183 -> "AArch64"; 40 -> "ARM"; 62 -> "x86-64"; 3 -> "x86"; else -> machine.toString() },
            "Entry: " + hex(word(24)), "Type: " + u16(16))
        val markers = listOf("/rustc/", "rustc", "panicked at", "RUST_BACKTRACE", "_RNv", "rust_eh_personality").filter { contains(data, it) }
        out += if (markers.isEmpty()) "Rust: no selected markers found" else "Rust indicators: " + markers.joinToString()
        val shoff = word(if (wide) 40 else 32)
        val stride = u16(if (wide) 58 else 46)
        val count = u16(if (wide) 60 else 48)
        val names = u16(if (wide) 62 else 50)
        if (count == 0 || stride < (if (wide) 64 else 40) || !valid(shoff, stride.toLong()*count)) {
            return out + "No supported section table (possibly stripped or extended)"
        }
        data class Section(val name: Long,val type: Long,val addr: Long,val off: Long,val size: Long,val link: Long,val ent: Long)
        val sections = (0 until count).map {
            val p = (shoff + it.toLong()*stride).toInt()
            Section(u32(p),u32(p+4),word(p+if(wide)16 else 12),word(p+if(wide)24 else 16),
                word(p+if(wide)32 else 20),u32(p+if(wide)40 else 24),word(p+if(wide)56 else 36))
        }
        val namesSection = sections.getOrNull(names)
        fun name(s: Section): String = namesSection?.let {
            if (valid(it.off,it.size) && s.name < it.size) str(it.off+s.name,it.off+it.size) else ""
        } ?: ""
        out += "SECTIONS (" + sections.size + ")"
        sections.take(2048).forEach { s ->
            out += name(s) + "  VA " + hex(s.addr) + "  file " + hex(s.off) + "  bytes " + s.size
        }
        out += "SYMBOLS (up to 12000)"
        var total = 0
        for (s in sections.filter { it.type == 2L || it.type == 11L }) {
            val table = sections.getOrNull(s.link.toInt()) ?: continue
            if (!valid(s.off,s.size) || !valid(table.off,table.size) || s.ent < (if (wide) 24 else 16)) continue
            for (i in 0 until minOf(s.size/s.ent,12000L).toInt()) {
                if (total >= 12000) break
                val p = (s.off+i.toLong()*s.ent).toInt()
                val index = u32(p)
                if (index >= table.size) continue
                val label = str(table.off+index,table.off+table.size)
                if (label.isBlank()) continue
                val value = word(p+if(wide)8 else 4)
                val size = word(p+if(wide)16 else 8)
                out += hex(value) + "  " + size + "B  " + label
                total++
            }
        }
        return out
    }

    // Decode the string pool and start/end elements of ordinary Android binary XML.
    fun axml(data: ByteArray): List<String> {
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        fun u16(p: Int) = b.getShort(p).toInt() and 65535
        fun i32(p: Int) = b.getInt(p)
        require(data.size >= 8 && u16(0)==3) { "Not binary Android XML" }
        var pool = emptyList<String>()
        val lines = mutableListOf<String>()
        var depth = 0
        var p = u16(2)
        fun string(i: Int) = pool.getOrElse(i) { "" }
        fun escape(s: String) = s.replace("&","&amp;").replace("<","&lt;").replace("\"","&quot;")
        while (p >= 8 && p <= data.size-8) {
            val type=u16(p); val h=u16(p+2); val size=i32(p+4)
            require(h>=8 && size>=h && size<=data.size-p) { "Malformed XML chunk" }
            val end=p+size
            when(type) {
                1 -> {
                    require(h>=28)
                    val count=i32(p+8); val utf8=i32(p+16) and 256 != 0; val start=i32(p+20)
                    require(count in 0..100000 && h+4L*count<=size && start in h..size)
                    pool=(0 until count).map { index ->
                        val rel=i32(p+h+4*index)
                        require(rel>=0 && rel < size-start)
                        var q=p+start+rel
                        fun len8(): Int { require(q<end); val v=data[q++].toInt() and 255; return if(v and 128!=0){require(q<end); ((v and 127) shl 8) or (data[q++].toInt() and 255)}else v }
                        fun len16(): Int { require(q+2<=end); val v=u16(q);q+=2;return if(v and 32768!=0){require(q+2<=end);val x=((v and 32767) shl 16) or u16(q);q+=2;x}else v }
                        if(utf8){len8();val n=len8();require(n>=0 && n<=end-q);String(data,q,n,Charsets.UTF_8)}
                        else {val n=len16();require(n>=0 && n.toLong()*2<=end-q);String(data,q,n*2,Charsets.UTF_16LE)}
                    }
                }
                0x102 -> {
                    require(h>=16 && size>=36)
                    val ext=p+h
                    require(ext<=end-20)
                    val tag=string(i32(ext+4));val start=u16(ext+8);val step=u16(ext+10);val count=u16(ext+12)
                    require(step>=20 && ext.toLong()+start+step.toLong()*count<=end)
                    val attrs=(0 until count).joinToString(" ") {
                        val a=ext+start+step*it;val ns=string(i32(a));val key=string(i32(a+4));val raw=i32(a+8)
                        val t=data[a+15].toInt() and 255;val v=i32(a+16)
                        val value=if(raw>=0)string(raw) else when(t){3->string(v);18->(v!=0).toString();16->v.toString();1->"@"+hex(v.toLong() and 0xffffffffL);else->hex(v.toLong() and 0xffffffffL)}
                        (if(ns=="http://schemas.android.com/apk/res/android") "android:" else "")+key+"=\""+escape(value)+"\""
                    }
                    lines += "  ".repeat(minOf(depth,40))+"<"+tag+(if(attrs.isEmpty())"" else " "+attrs)+">"
                    depth++
                }
                0x103 -> {require(h>=16 && p+h<=end-8);depth=maxOf(0,depth-1);lines+="  ".repeat(minOf(depth,40))+"</"+string(i32(p+h+4))+">"}
            }
            if(lines.size>=20000)break
            p+=size
        }
        return lines
    }
}
