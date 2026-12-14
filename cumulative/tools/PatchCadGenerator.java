import java.nio.file.*;
import jdk.internal.org.objectweb.asm.*;
import jdk.internal.org.objectweb.asm.tree.*;

/** Keep the standard sorting logic, but never join separated CAD strokes. */
public final class PatchCadGenerator implements Opcodes {
    public static void main(String[] args)throws Exception{
        ClassReader reader=new ClassReader(Files.readAllBytes(Paths.get(args[0])));
        ClassNode node=new ClassNode(ASM8);
        reader.accept(node,0);
        String root="com/kenjoy/kenjoycnc/";
        if(!node.name.equals(root+"processTabs/DxfTab")||!node.superName.equals(root+"processTabs/SvgTab")||
            node.methods.stream().anyMatch(m->m.name.equals("getGcodeGenerator")))throw new IllegalStateException("Unexpected CAD tab");
        MethodNode m=new MethodNode(ASM8,ACC_PUBLIC,"getGcodeGenerator","()L"+root+"c/a;",null,null);
        m.visitCode();
        m.visitVarInsn(ALOAD,0);m.visitFieldInsn(GETFIELD,node.name,"file","Ljava/io/File;");
        Label ready=new Label();
        m.visitJumpInsn(IFNONNULL,ready);
        m.visitInsn(ACONST_NULL);m.visitInsn(ARETURN);
        m.visitLabel(ready);m.visitFrame(F_SAME,0,null,0,null);
        m.visitTypeInsn(NEW,root+"c/c");m.visitInsn(DUP);
        m.visitVarInsn(ALOAD,0);m.visitFieldInsn(GETFIELD,node.name,"window","L"+root+"KenjoyDraw;");
        m.visitMethodInsn(INVOKEVIRTUAL,root+"KenjoyDraw","c","()L"+root+"G;",false);
        m.visitInsn(ICONST_1);m.visitMethodInsn(INVOKEVIRTUAL,root+"G","a","(Z)Ljava/util/List;",false);
        m.visitInsn(FCONST_0);m.visitInsn(ICONST_1);
        m.visitMethodInsn(INVOKESPECIAL,root+"c/c","<init>","(Ljava/util/List;FZ)V",false);
        m.visitInsn(ARETURN);m.visitMaxs(5,1);m.visitEnd();
        node.methods.add(m);
        ClassWriter writer=new ClassWriter(reader,ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        Files.write(Paths.get(args[1]),writer.toByteArray());
    }
}
