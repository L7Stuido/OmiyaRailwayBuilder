package cn.axiomroads.loft;

import com.moulberry.axiom.mask.MaskContext;
import com.moulberry.axiom.mask.MaskElement;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Resolve once: Axiom 6 stores the current cell on the context; 5 passes it to test. */
public final class AxiomMaskCompat {
    private static final MethodHandle TEST = resolve();
    private AxiomMaskCompat() {}

    private static MethodHandle resolve() {
        var lookup = MethodHandles.publicLookup();
        try {
            try {
                var position = lookup.findVirtual(MaskContext.class, "setPosition",
                    MethodType.methodType(void.class, int.class, int.class, int.class));
                var test = lookup.findVirtual(MaskElement.class, "test",
                    MethodType.methodType(boolean.class, MaskContext.class));
                return MethodHandles.lookup().findStatic(AxiomMaskCompat.class, "modern",
                    MethodType.methodType(boolean.class, MethodHandle.class, MethodHandle.class,
                        MaskElement.class, MaskContext.class, int.class, int.class, int.class))
                    .bindTo(position).bindTo(test);
            } catch (NoSuchMethodException legacy) {
                var reset = lookup.findVirtual(MaskContext.class, "reset", MethodType.methodType(MaskContext.class));
                var test = lookup.findVirtual(MaskElement.class, "test",
                    MethodType.methodType(boolean.class, MaskContext.class, int.class, int.class, int.class));
                return MethodHandles.filterArguments(test, 1, reset);
            }
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static boolean modern(MethodHandle position, MethodHandle test, MaskElement mask,
                                  MaskContext context, int x, int y, int z) throws Throwable {
        position.invokeExact(context, x, y, z);
        return (boolean) test.invokeExact(mask, context);
    }

    public static boolean test(MaskElement mask, MaskContext context, int x, int y, int z) {
        try {
            return (boolean) TEST.invokeExact(mask, context, x, y, z);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException("Axiom 遮罩接口调用失败", e);
        }
    }
}
