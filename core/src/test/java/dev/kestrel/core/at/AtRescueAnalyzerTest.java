package dev.kestrel.core.at;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class AtRescueAnalyzerTest {

    static byte[] cls(String name, String superName, Consumer<MethodVisitor> body, String... extraMethods) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, name, null, superName, null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "run", "()V", null, null);
        mv.visitCode();
        body.accept(mv);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(4, 4);
        mv.visitEnd();
        for (String m : extraMethods) {
            int p = m.indexOf('(');
            MethodVisitor x = cw.visitMethod(Opcodes.ACC_PUBLIC, m.substring(0, p), m.substring(p), null, null);
            x.visitCode();
            x.visitInsn(Opcodes.RETURN);
            x.visitMaxs(1, 1);
            x.visitEnd();
        }
        cw.visitEnd();
        return cw.toByteArray();
    }

    @Test
    void parsesAccessTransformerLines() {
        List<AtEntry> e = AtEntry.parse("""
                # comment
                public-f net.minecraft.client.Minecraft fps # trailing
                protected net.minecraft.world.level.Level tick(I)V
                public net.minecraft.client.gui.Gui
                public net.minecraft.world.entity.Entity *()
                bogus line here
                """);
        assertEquals(4, e.size());
        assertEquals(new AtEntry("public", "-f", "net/minecraft/client/Minecraft", "fps", null), e.get(0));
        assertEquals(AtEntry.Kind.METHOD, e.get(1).kind());
        assertEquals(AtEntry.Kind.CLASS, e.get(2).kind());
        assertEquals("", e.get(3).desc());
        assertTrue(e.get(0).covers(new AtEntry("protected", "", "net/minecraft/client/Minecraft", "fps", null)));
        assertFalse(e.get(1).covers(new AtEntry("public", "", "net/minecraft/world/level/Level", "tick", "(I)V")));
    }

    @Test
    void sortsEntriesIntoUnusedRewriteHardAndCovered() {
        var u = new AtRescueAnalyzer.Usage();
        // Reads Minecraft.fps, calls Level.tick(I)V, creates a Widget.
        AtRescueAnalyzer.scan(cls("mod/Hud", "java/lang/Object", mv -> {
            mv.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraft/client/Minecraft", "fps", "I");
            mv.visitInsn(Opcodes.POP);
            mv.visitInsn(Opcodes.ACONST_NULL);
            mv.visitInsn(Opcodes.ICONST_0);
            mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/level/Level", "tick", "(I)V", false);
            mv.visitTypeInsn(Opcodes.NEW, "net/minecraft/client/Widget");
            mv.visitInsn(Opcodes.DUP);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "net/minecraft/client/Widget", "<init>", "()V", false);
            mv.visitInsn(Opcodes.POP);
        }), u);
        // Overrides Screen.renderBlur()V, which the AT makes overridable.
        AtRescueAnalyzer.scan(cls("mod/MyScreen", "net/minecraft/client/Screen", mv -> {}, "renderBlur()V"), u);

        List<AtEntry> entries = AtEntry.parse("""
                public net.minecraft.client.Minecraft fps
                public net.minecraft.world.level.Level tick(I)V
                public net.minecraft.client.Widget <init>()V
                public net.minecraft.client.Screen renderBlur()V
                public net.minecraft.client.Options gamma
                public net.minecraft.client.Unrelated go()V
                """);
        var others = AtEntry.parse("public net.minecraft.world.level.Level tick(I)V");
        var report = AtRescueAnalyzer.judge(Path.of("x.jar"), entries, u, others);
        var v = report.entries().stream().map(AtRescueAnalyzer.EntryResult::verdict).toList();
        assertEquals(List.of(
                AtRescueAnalyzer.Verdict.REWRITE,   // fps read
                AtRescueAnalyzer.Verdict.COVERED,   // another mod opens tick already
                AtRescueAnalyzer.Verdict.REWRITE,   // new Widget()
                AtRescueAnalyzer.Verdict.HARD,      // override
                AtRescueAnalyzer.Verdict.UNUSED,
                AtRescueAnalyzer.Verdict.UNUSED), v);
        assertEquals(AtRescueAnalyzer.Verdict.HARD, report.overall());
        assertTrue(report.firstHardReason().contains("overrides Screen.renderBlur"), report.firstHardReason());
    }

    @Test
    void subclassingThroughAPrivateConstructorIsHard() {
        var u = new AtRescueAnalyzer.Usage();
        AtRescueAnalyzer.scan(cls("mod/Btn", "net/minecraft/client/Button", mv -> {}), u);
        // a constructor calling super(I)
        var cw = new ClassWriter(0);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "mod/Btn2", null, "net/minecraft/client/Button", null);
        var mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "net/minecraft/client/Button", "<init>", "(I)V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(2, 1);
        mv.visitEnd();
        AtRescueAnalyzer.scan(cw.toByteArray(), u);
        var report = AtRescueAnalyzer.judge(Path.of("x.jar"),
                AtEntry.parse("public net.minecraft.client.Button <init>(I)V"), u, List.of());
        assertEquals(AtRescueAnalyzer.Verdict.HARD, report.overall());
    }
}
