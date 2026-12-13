package app.revanced.patches.vkvideo.sponsorskip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Kills the register-typing class of `VerifyError` for every injected class (#124 device
 * round: `PlayedSections.draw` read `thickHost` into the `this`/p0 register, so every later
 * `iput thick` / `iget-boolean round|boundary` ran on an `Object`-typed register —
 * `[0xA9] cannot access instance field float ... from object of type Object`; ART rejects
 * the class and the patch goes inert).
 *
 * Two structural invariants, enforced against the emitted smali:
 *
 *  1. `p0` (`this`) is never written in an injected instance method. Writing it is legal
 *     dex in principle, but only while the register is not reused as the receiver
 *     afterwards; the whole class of escapes disappears when p0 is read-only.
 *  2. No register is used as the base of an `iget`/`iput` on a typed field while its
 *     verifier type can be `Object` (or a primitive). This is a small forward dataflow
 *     over the label graph: writes set the register's type, branches merge by union, and
 *     the check is conservative on purpose. `Object` is only tolerated for fields whose
 *     own declaration is `Object`.
 *
 * `const 0` keeps a distinct `zero` type — it is valid as an object reference (null) as
 * well. `aget-object`/`move-result-object` use known types where available and `?`
 * (always compatible) where the array/return type does not resolve statically.
 */
class RegisterTypeAuditTest {

    private val primitive = setOf("prim")
    private val objectType = "obj:Ljava/lang/Object;"

    private data class Method(
        val signature: String,
        val descriptor: String,
        val body: List<String>,
        val static: Boolean,
        val paramWidths: List<Int>,
    ) {
        val params: Int = paramWidths.sum() + if (static) 0 else 1
        val classDescriptor: String = descriptor
    }

    private val descriptorToken = Regex("""\[*(?:\$\w+|L[^;]+;|[ZBCSIJFDV])""")
    private val methodStart = Regex("""\.method\s+(.+)$""")
    private val methodEnd = Regex("""\.end method""")
    private val registers = Regex("""\.registers\s+(\d+)""")
    private val locals = Regex("""\.locals\s+(\d+)""")
    private val classLine = Regex("""\.class[^\n]*?(L[^;\s]+;|\$\w+)""")
    private val fieldBase = Regex("""^i(?:get|put)(?:-\w+)?\s+\S+,\s*(p?\d+|v\d+)\s*,\s*(L[^;\s]+;|\$?\w+)""")
    private val writeOp = Regex("""^([\w/-]+)\s+(p?\d+|v\d+)(?:,|/|$)""")
    private val moveSource = Regex("""^[\w/-]+\s+(?:p?\d+|v\d+)\s*,\s*(p?\d+|v\d+)""")
    private val returnType = Regex("""\)(\S+)$""")
    private val fieldType = Regex("""->[^:]+:(\$?\w+;|L[^;]+;|\[+[ZBCSIJFD])""")
    private val castType = Regex("""(?:,-|\s)(\$?\w+;|L[^;]+;|\[+[ZBCSIJFD])""")
    private val label = Regex("""^:(\w+)""")
    private val jump = Regex("""^if-\w+\s+(?:p?\d+|v\d+)(?:,\s*(?:p?\d+|v\d+))?,\s*:(\w+)""")

    private fun parse(descriptor: String, source: String): List<Method> {
        val lines = source.lines()
        val methods = mutableListOf<Method>()
        var index = 0
        while (index < lines.size) {
            val start = methodStart.find(lines[index]) ?: run { index++; null } ?: continue
            val signature = start.groupValues[1]
            val body = lines.asSequence().drop(index + 1).takeWhile { !methodEnd.containsMatchIn(it) }.toList()
            val static = " static " in " $signature "
            val paramWidths = descriptorToken
                .findAll(signature.substringAfter('(').substringBeforeLast(')'))
                .map { width(it.value) }
                .toList()
            methods += Method(signature, descriptor, body, static, paramWidths)
            index += 1 + body.size
        }
        return methods
    }

    /** Register words a descriptor occupies: `J`/`D` are two, everything else one. */
    private fun width(token: String): Int =
        if (token.startsWith('[')) 1 else if (token == "J" || token == "D") 2 else 1

    private fun registersOf(method: Method): Int? {
        val params = method.params
        val code = method.body.filterNot { it.trim().startsWith('#') }
        val total = code.firstNotNullOfOrNull { registers.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            ?: code.firstNotNullOfOrNull { locals.find(it)?.groupValues?.get(1)?.toIntOrNull() }?.plus(params)
            ?: return null
        return total
    }

    /** Every write to `p0` in an injected instance method. */
    @Test
    fun `p0 is never written in an injected instance method`() {
        val violations = mutableListOf<String>()
        forEachMethod { method, total ->
            if (method.static) return@forEachMethod
            val p0 = "v${total - method.params}"
            fun offset(register: String) = "v${total - method.params + register.drop(1).toInt()}"
           
            for ((offset, raw) in method.body.withIndex()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith(('.'))) continue
                if (line.startsWith("iput") || line.startsWith("sput")) continue
                if (line.startsWith("if-") || line.startsWith("invoke") || line.startsWith("goto") ||
                    line.startsWith("return") || line.startsWith("throw") || line.startsWith("filled-new")
                ) continue
                val destination = Regex("""^[\w/-]+\s+(p?\d+|v\d+)(?:,|/|$)""").find(line)?.groupValues?.get(1)
                val normalised = destination?.let {
                    if (it.startsWith('p')) offset(it) else it
                }
                if (normalised == p0) {
                    violations += "${method.descriptor} ${method.signature}: ${line.trim()} (line ${offset + 1})"
                }
            }
        }
        assertEquals(emptyList<String>(), violations, violations.joinToString("\n"))
    }

    /** No field base may be `Object`/primitive typed for a field declared on another class. */
    @Test
    fun `no field base is used after an object or primitive retype`() {
        val violations = mutableListOf<String>()
        forEachMethod { method, total ->
            violations += checkMethod(method, total)
        }
        assertEquals(emptyList<String>(), violations, violations.joinToString("\n"))
    }

    private fun checkMethod(method: Method, total: Int): List<String> {
        val body = method.body.map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith('.') && !it.startsWith('#') }
        if (body.isEmpty()) return emptyList()
        val offset = total - method.params // index of p0 / first param

        fun normalise(register: String): Int =
            if (register.startsWith('p')) offset + (register.drop(1).toIntOrNull() ?: 0) else register.drop(1).toIntOrNull() ?: 0

        // split into basic blocks on labels
        val labels = mutableMapOf<String, Int>()
        val blocks = mutableListOf<MutableList<Pair<Int, String>>>()
        var current = mutableListOf<Pair<Int, String>>()
        for ((position, line) in body.withIndex()) {
            val name = label.find(line)
            if (name != null) {
                blocks += current
                labels[name.groupValues[1]] = blocks.size
                current = mutableListOf()
                continue
            }
            current += position to line
            if (line.startsWith("if-") || line.startsWith("goto") || line.startsWith("return") ||
                line.startsWith("throw") || line.startsWith("packed-switch") || line.startsWith("sparse-switch")
            ) {
                blocks += current
                current = mutableListOf()
            }
        }
        blocks += current

        val successors = List(blocks.size) { index ->
            val block = blocks[index]
            if (block.isEmpty()) return@List if (index + 1 < blocks.size) listOf(index + 1) else emptyList()
            val last = block.last().second
            buildList {
                if (last.startsWith("goto")) add(labels.getValue(last.substringAfterLast(':').trim()))
                else if (!last.startsWith("return") && !last.startsWith("throw") && index + 1 < blocks.size) add(index + 1)
                jump.find(last)?.let { add(labels.getValue(it.groupValues[1])) }
            }
        }

        val initial = mutableMapOf<Int, MutableSet<String>>()
        if (!method.static) initial[offset] = mutableSetOf("obj:${method.classDescriptor}")
        var cursor = offset + (if (method.static) 0 else 1)
        for (match in descriptorToken.findAll(method.signature.substringAfter('(').substringBeforeLast(')'))) {
            val descriptor = match.value
            initial[cursor] = mutableSetOf(if (descriptor.trimStart('[').first() in "ZBCSIJFD") "prim" else "obj:$descriptor")
            cursor += width(descriptor)
        }

        val states = arrayOfNulls<MutableMap<Int, MutableSet<String>>>(blocks.size)
        states[0] = initial
        val problems = mutableListOf<String>()
        val work = ArrayDeque<Int>().also { it.add(0) }
        var steps = 0
        while (work.isNotEmpty() && steps++ < 20_000) {
            val index = work.removeFirst()
            val incoming = states[index] ?: continue
            val state = incoming.mapValuesTo(mutableMapOf()) { it.value.toMutableSet() }
            var lastReturn = "Ljava/lang/Object;"
            for ((position, line) in blocks[index]) {
                if (line.startsWith("invoke")) {
                    returnType.find(line)?.let { lastReturn = it.groupValues[1] }
                }
                fieldBase.find(line)?.let { match ->
                    val register = normalise(match.groupValues[1])
                    val declaration = match.groupValues[2].trimEnd(';')
                    if (declaration != "Ljava/lang/Object") {
                        val types = state[register] ?: emptySet()
                        if (types.any { it in primitive || it == objectType }) {
                            problems += "${method.descriptor} ${method.signature}: ${line.trim()} (base v$register types $types)"
                        }
                    }
                }
                val write = writeOp.find(line) ?: continue
                val opcode = write.groupValues[1]
                val destination = normalise(write.groupValues[2])
                val source = moveSource.find(line)?.groupValues?.get(1)?.let(::normalise)
                when {
                    opcode == "iget-object" -> state[destination] = mutableSetOf(fieldType.find(line)?.let { "obj:${it.groupValues[1]}" } ?: objectType)
                    opcode == "sget-object" -> state[destination] = mutableSetOf(fieldType.find(line)?.let { "obj:${it.groupValues[1]}" } ?: objectType)
                    opcode == "new-instance" || opcode == "check-cast" ->
                        state[destination] = mutableSetOf(castType.find(line)?.let { "obj:${it.groupValues[1]}" } ?: objectType)
                    opcode.startsWith("move-object") ->
                        state[destination] = state[source]?.toMutableSet() ?: mutableSetOf(objectType)
                    opcode == "move-result-object" -> state[destination] = mutableSetOf("obj:$lastReturn")
                    opcode == "aget-object" -> state[destination] = mutableSetOf("obj:?")
                    opcode == "const-class" || opcode == "const-string" -> state[destination] = mutableSetOf(objectType)
                    opcode.startsWith("const") -> {
                        val value = line.substringAfter(',').trim()
                        state[destination] = mutableSetOf(if (value in setOf("0x0", "0")) "zero" else "prim")
                    }
                    opcode.startsWith("move-result") -> state[destination] = mutableSetOf("prim")
                    opcode.startsWith("iget") || opcode.startsWith("sget") -> state[destination] = mutableSetOf("prim")
                    opcode.startsWith("move") ->
                        state[destination] = state[source]?.toMutableSet() ?: mutableSetOf("prim")
                    opcode.startsWith("add") || opcode.startsWith("sub") || opcode.startsWith("mul") ||
                        opcode.startsWith("div") || opcode.startsWith("rem") || opcode.startsWith("and") ||
                        opcode.startsWith("or") || opcode.startsWith("xor") || opcode.startsWith("shl") ||
                        opcode.startsWith("shr") || opcode.startsWith("ushr") || opcode.startsWith("int-to") ||
                        opcode.startsWith("float-to") || opcode.startsWith("long-to") || opcode.startsWith("double-to") ||
                        opcode.startsWith("neg") || opcode.startsWith("not") || opcode == "array-length" ||
                        opcode.startsWith("cmp") -> state[destination] = mutableSetOf("prim")
                }
            }
            for (next in successors[index]) {
                val existing = states[next]
                if (existing == null) {
                    states[next] = state.mapValuesTo(mutableMapOf()) { it.value.toMutableSet() }
                    work.addLast(next)
                } else {
                    var changed = false
                    for ((register, types) in state) {
                        val bucket = existing.getOrPut(register) { mutableSetOf() }
                        if (bucket.addAll(types)) changed = true
                    }
                    if (changed) work.addLast(next)
                }
            }
        }
        return problems
    }

    private fun forEachMethod(action: (Method, Int) -> Unit) {
        var checked = 0
        sponsorSkipSources().forEach { (descriptor, source) ->
            // the class line is the descriptor's declaration; methods carry it verbatim
            val cls = classLine.find(source)?.groupValues?.get(1) ?: descriptor
            for (method in parse(cls, source)) {
                val total = registersOf(method) ?: continue
                checked++
                action(method, total)
            }
        }
        assertTrue(checked > 40, "the scan found no methods ($checked)")
    }
}
