package com.fader.mobil.testutil

import java.lang.reflect.Field

/**
 * JDK 17+ refuses to write final fields through reflection, and the engine
 * keeps its executors in final fields. Tests swap them with pausable ones
 * through Unsafe so interleavings are deterministic. Test-only helper.
 */
object FinalFields {

    private val unsafe: Any
    private val putObject: java.lang.reflect.Method
    private val objectFieldOffset: java.lang.reflect.Method
    private val staticFieldBase: java.lang.reflect.Method
    private val staticFieldOffset: java.lang.reflect.Method

    init {
        val cls = Class.forName("sun.misc.Unsafe")
        val theUnsafe = cls.getDeclaredField("theUnsafe").apply { isAccessible = true }
        unsafe = theUnsafe.get(null)
        putObject = cls.getMethod(
            "putObject", Any::class.java, Long::class.javaPrimitiveType, Any::class.java,
        )
        objectFieldOffset = cls.getMethod("objectFieldOffset", Field::class.java)
        staticFieldBase = cls.getMethod("staticFieldBase", Field::class.java)
        staticFieldOffset = cls.getMethod("staticFieldOffset", Field::class.java)
    }

    fun set(target: Any?, field: Field, value: Any?) {
        field.isAccessible = true
        if (java.lang.reflect.Modifier.isStatic(field.modifiers)) {
            putObject.invoke(
                unsafe,
                staticFieldBase.invoke(unsafe, field),
                staticFieldOffset.invoke(unsafe, field) as Long,
                value,
            )
        } else {
            putObject.invoke(
                unsafe,
                target,
                objectFieldOffset.invoke(unsafe, field) as Long,
                value,
            )
        }
    }
}
