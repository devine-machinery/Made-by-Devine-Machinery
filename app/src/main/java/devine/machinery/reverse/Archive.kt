package devine.machinery.reverse

import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import java.security.MessageDigest
import org.jf.dexlib2.Opcodes
import org.jf.dexlib2.dexbacked.DexBackedDexFile
import org.jf.dexlib2.iface.instruction.ReferenceInstruction
import org.jf.dexlib2.iface.instruction.OffsetInstruction
import org.jf.dexlib2.iface.instruction.OneRegisterInstruction
import org.jf.dexlib2.iface.instruction.TwoRegisterInstruction
import org.jf.dexlib2.iface.instruction.ThreeRegisterInstruction
import org.jf.dexlib2.util.ReferenceUtil

data class Entry(val path: String, val size: Long) {
    val dex get()=path.endsWith(".dex",true)
    val elf get()=path.endsWith(".so",true)
}
data class Project(val file: File,val name: String,val entries: List<Entry>,val sha: String) {
    val dex = entries.filter { it.dex }
    val native = entries.filter { it.elf }
    val flutter = entries.any { it.path.startsWith("assets/flutter_assets/") }
}

object Archive {
    const val LIMIT = 80 * 1024 * 1024
    fun copy(input: InputStream, output: java.io.OutputStream, limit: Long) {
        val buf=ByteArray(65536); var total=0L
        while(true){ val n=input.read(buf);if(n<0)break;total+=n;require(total<=limit){"Size limit exceeded"};output.write(buf,0,n) }
    }
    fun open(file: File,name: String): Project {
        val entries=ZipFile(file).use { zip ->
            val e=zip.entries().asSequence().filterNot{it.isDirectory}.take(50001).map{Entry(it.name,it.size)}.toList()
            require(e.size<=50000){"Too many ZIP entries"}
            require(e.any{it.path=="AndroidManifest.xml"}){"Not an Android APK"}
            e.sortedBy{it.path}
        }
        val md=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;md.update(b,0,n)} }
        return Project(file,name,entries,md.digest().joinToString(""){"%02x".format(it.toInt() and 255)})
    }
    fun read(p: Project,e: Entry): ByteArray {
        require(e.size in 0..LIMIT.toLong()){"Entry exceeds 80 MiB preview limit"}
        return ZipFile(p.file).use { zip ->
            val item=zip.getEntry(e.path) ?: error("Missing entry")
            zip.getInputStream(item).use { input -> java.io.ByteArrayOutputStream().use { out -> copy(input,out,LIMIT.toLong());out.toByteArray() } }
        }
    }
    private fun dex(data: ByteArray)=DexBackedDexFile.fromInputStream(Opcodes.forApi(35),data.inputStream().buffered())
    fun classes(data: ByteArray): List<String> = dex(data).classes.map{it.type}.sorted()
    fun code(data: ByteArray,name: String): List<String> {
        val c=dex(data).classes.firstOrNull{it.type==name}?:error("Missing class")
        val out=mutableListOf(c.type,"extends "+c.superclass)
        c.interfaces.forEach{out+="implements "+it}
        c.fields.forEach{out+="field "+it.name+": "+it.type}
        for(m in c.methods){
            out+="";out+=m.name+"("+m.parameterTypes.joinToString("")+")"+m.returnType
            val impl=m.implementation ?: continue
            out+="registers "+impl.registerCount
            var offset=0
            for(i in impl.instructions){
                val registers=when(i){is ThreeRegisterInstruction->" v"+i.registerA+", v"+i.registerB+", v"+i.registerC;is TwoRegisterInstruction->" v"+i.registerA+", v"+i.registerB;is OneRegisterInstruction->" v"+i.registerA;else->""}
                val ref=if(i is ReferenceInstruction) " "+ReferenceUtil.getReferenceString(i.reference) else ""
                val target=if(i is OffsetInstruction) " -> "+Binary.hex((offset+i.codeOffset).toLong()) else ""
                out+=Binary.hex(offset.toLong())+"  "+i.opcode.name+registers+ref+target
                offset+=i.codeUnits
                if(out.size>=30000)return out+"[Preview limit reached]"
            }
        }
        return out
    }
}
