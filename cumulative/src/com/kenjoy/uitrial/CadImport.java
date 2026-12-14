package com.kenjoy.uitrial;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.swing.*;

/** Work on a private copy. The original file is never opened for writing. */
final class CadImport {
    private static final long LIMIT=32L*1024*1024;
    private static final Set<String> TYPES=new HashSet<>(Arrays.asList("LINE","LWPOLYLINE","CIRCLE","ARC"));
    private static final class Group {
        final String layer,type,reason;
        int count;
        Group(String layer,String type,String reason){this.layer=layer;this.type=type;this.reason=reason;}
    }
    private final Map<String,Group> groups=new LinkedHashMap<>();
    private final Map<String,Integer> counts=new LinkedHashMap<>();
    private final Map<Integer,String> converted=new HashMap<>();
    private int total,convertedSize;
    private final Set<Integer> patterned=new HashSet<>();
    private final List<String> lines;
    private final Map<Integer,String> layers=new TreeMap<>();
    private int start,end,omitted,units;
    private final boolean originalDxf;
    private final Path dir;
    private final String name;

    static boolean dwg(File f){return f.getName().toLowerCase(Locale.ROOT).endsWith(".dwg");}
    private static File console()throws IOException{
        String root=System.getenv("ProgramW6432");
        if(root==null)root=System.getenv("ProgramFiles");
        for(int year=2030;year>=2016;year--){
            File exe=new File(root,"Autodesk/AutoCAD "+year+"/accoreconsole.exe");
            if(exe.isFile())return exe;
        }
        throw new IOException("未找到 AutoCAD Core Console，请先另存为 ASCII DXF。");
    }
    private Path convert(File source)throws Exception{
        byte[] header=new byte[6];
        try(DataInputStream in=new DataInputStream(new FileInputStream(source))){in.readFully(header);}
        if(!new String(header,StandardCharsets.US_ASCII).matches("AC10[0-9]{2}"))throw new IOException("DWG 文件头无效");
        Path copy=Files.copy(source.toPath(),dir.resolve("input.dwg"));
        Path script=dir.resolve("export.scr"),output=dir.resolve("output.dxf");
        Files.write(script,Arrays.asList("_.DXFOUT","output.dxf","16","_.QUIT","_Y"),StandardCharsets.US_ASCII);
        Process p=new ProcessBuilder(console().getAbsolutePath(),"/i",copy.toString(),"/s",script.toString(),"/l","en-US")
            .directory(dir.toFile()).redirectErrorStream(true).redirectOutput(dir.resolve("console.log").toFile()).start();
        try{
            p.getOutputStream().close();
            if(!p.waitFor(90,TimeUnit.SECONDS))throw new IOException("AutoCAD 转换超时");
            if(p.exitValue()!=0||!Files.isRegularFile(output))throw new IOException("AutoCAD 转换失败，请检查图纸或另存为 ASCII DXF");
        }finally{
            if(p.isAlive())p.destroyForcibly().waitFor(5,TimeUnit.SECONDS);
            try(DirectoryStream<Path> files=Files.newDirectoryStream(dir)){
                for(Path f:files)if(!Files.isDirectory(f))f.toFile().deleteOnExit();
            }
        }
        return output;
    }
    CadImport(File source)throws Exception{
        if(Files.size(source.toPath())>LIMIT)throw new IOException("CAD 文件超过 32 MB");
        originalDxf=!dwg(source);
        dir=Files.createTempDirectory("kenjoy-cad-");
        dir.toFile().deleteOnExit();
        name=source.getName().replaceFirst("(?i)\\.(dwg|dxf)$","")+".dxf";
        Path path=dwg(source)?convert(source):source.toPath();
        if(Files.size(path)>LIMIT)throw new IOException("DXF 文件超过 32 MB");
        List<String> data;
        try{data=Files.readAllLines(path,StandardCharsets.UTF_8);}
        catch(java.nio.charset.MalformedInputException ex){data=Files.readAllLines(path,java.nio.charset.Charset.forName("GBK"));}
        lines=data;
        if(!lines.isEmpty())lines.set(0,lines.get(0).replace("\ufeff",""));
        for(int i=0;i+3<lines.size();i+=2){
            if(pair(i,"0","LAYER")){
                for(int j=i+2;j+1<lines.size()&&!code(j,"0");j+=2)
                    if(code(j,"2")){counts.putIfAbsent(lines.get(j+1).trim(),0);break;}
            }
            if(pair(i,"9","$INSUNITS"))units=Integer.parseInt(lines.get(i+3).trim());
            if(pair(i,"0","SECTION")&&pair(i+2,"2","ENTITIES")){start=i+4;break;}
        }
        if(start==0)throw new IOException("缺少 ENTITIES，请使用 ASCII DXF");
        CadLineTypes styles=new CadLineTypes(lines,start);
        for(int i=start;i+1<lines.size();){
            if(Thread.interrupted())throw new InterruptedException();
            if(pair(i,"0","ENDSEC")){end=i;break;}
            if(!code(i,"0"))throw new IOException("DXF 实体格式错误");
            String type=lines.get(i+1).trim(),layer="0";
            boolean ok=true;
            int j=i+2;
            for(;j+1<lines.size()&&!code(j,"0");j+=2){
                if(code(j,"8"))layer=lines.get(j+1).trim();
                if(pair(j,"67","1")||pair(j,"60","1"))ok=false;
                if(code(j,"30")||code(j,"31")||code(j,"38")||code(j,"210")||code(j,"220")||code(j,"230")){
                    if(Double.parseDouble(lines.get(j+1).trim())!=(code(j,"230")?1:0))ok=false;
                }
            }
            String reason=ok?"":"隐藏、图纸空间或非平面";
            if(ok&&TYPES.contains(type)){
                try{
                    String expanded=styles.expand(i,j,type,layer);
                    if(expanded!=null){
                        converted.put(i,expanded);
                        patterned.add(i);
                        convertedSize+=expanded.length();
                        if(convertedSize>LIMIT)throw new IOException("展开后的 CAD 路径过多，请分图导入");
                    }
                }catch(IllegalArgumentException unsupported){reason="无法转换该线型";}
            }else if(ok){
                try{
                    String paths=new CadGeometry(lines,i,j,layer).paths();
                    if(paths.isEmpty())throw new IllegalArgumentException();
                    convertedSize+=paths.length();
                    if(convertedSize>LIMIT)throw new IOException("展开后的 CAD 路径过多，请分图导入");
                    converted.put(i,paths);
                }catch(IllegalArgumentException unsupported){reason="仅列出，暂不转换";}
            }
            counts.merge(layer,1,Integer::sum);
            total++;
            String key=layer+"\t"+type+"\t"+reason;
            Group group=groups.get(key);
            if(group==null){group=new Group(layer,type,reason);groups.put(key,group);}
            group.count++;
            if(reason.isEmpty())layers.put(i,key);else omitted++;
            i=j;
        }
        if(end==0)throw new IOException("实体段不完整");
    }
    private boolean code(int i,String key){return key.equals(lines.get(i).trim());}
    private boolean pair(int i,String key,String value){return code(i,key)&&code(i+1,value);}
    static boolean primary(String layer){
        return !layer.toUpperCase(Locale.ROOT).matches("(DIM.*|HATCH.*|HIDDEN.*|CENTER.*|LOAD|BREAK|TEXT.*|DEFPOINTS|.*(标注|中心线|辅助|剖面|虚线|文字|填充).*)");
    }
    private static String label(String key){
        switch(key.toUpperCase(Locale.ROOT)){
            case "SHAFT":return "轴";
            case "KEY":return "键与键槽";
            case "GEAR":return "齿轮";
            case "CENTER":return "中心线";
            case "SLEEVE":return "轴套";
            case "BEARING":return "轴承";
            case "THREAD":return "螺纹";
            case "HOUSING":return "箱体";
            case "CAP":return "端盖";
            case "PULLEY":return "带轮";
            case "FASTENER":return "紧固件";
            case "SHIM":return "调整垫片";
            case "SEAL":return "密封件";
            case "LOAD":return "载荷";
            case "BREAK":return "断裂线";
            case "HIDDEN":return "隐藏线";
            case "DIM":case "DIMENSION":return "尺寸标注";
            case "HATCH":return "剖面填充";
            case "TEXT":return "单行文字";
            case "MTEXT":return "多行文字";
            case "SOLID":return "实心图元";
            case "LINE":return "直线";
            case "LWPOLYLINE":return "轻量多段线";
            case "POLYLINE":return "多段线";
            case "CIRCLE":return "圆";
            case "ARC":return "圆弧";
            case "POINT":return "点";
            case "ELLIPSE":return "椭圆";
            case "SPLINE":return "样条曲线";
            case "INSERT":return "块参照";
            case "LEADER":return "引线";
            case "0":return "默认图层";
            case "DEFPOINTS":return "标注定义点";
            default:return "自定义";
        }
    }
    private static String description(Group g){
        if(!g.reason.isEmpty())return g.reason;
        switch(g.type){
            case "HATCH":return "剖面线";
            case "TEXT":return "文字轮廓";
            case "SOLID":return g.layer.equalsIgnoreCase("DIM")?"箭头轮廓":"实体轮廓";
            default:return "沿线绘制";
        }
    }
    File choose(Component parent)throws IOException{
        JPanel options=new JPanel(new BorderLayout(8,8)),list=new JPanel(new java.awt.GridBagLayout());
        Map<String,JCheckBox> boxes=new LinkedHashMap<>();
        JCheckBox legacy=new JCheckBox("原解析器兼容模式（读取整份图纸，不按勾选过滤）");
        JLabel summary=new JLabel();
        Runnable update=()->{
            int n=0;
            for(Map.Entry<String,JCheckBox> e:boxes.entrySet())if(e.getValue().isSelected())n+=groups.get(e.getKey()).count;
            summary.setText(counts.size()+" 个图层    "+total+" 个图元    "+(legacy.isSelected()?"整图解析":"已选 "+n+" 个")+(omitted==0?"":"    仅列出 "+omitted+" 个"));
        };
        java.awt.GridBagConstraints cell=new java.awt.GridBagConstraints();
        cell.insets=new java.awt.Insets(2,6,2,8);
        cell.fill=java.awt.GridBagConstraints.HORIZONTAL;
        cell.gridy=0;
        String[] titles={"图层及中文含义","图元类型","数量","预览方式"};
        for(int col=0;col<4;col++){cell.gridx=col;cell.weightx=col==0?1:0;list.add(new JLabel(titles[col]),cell);}
        Map<String,List<Map.Entry<String,Group>>> byLayer=new LinkedHashMap<>();
        for(Map.Entry<String,Group> e:groups.entrySet())byLayer.computeIfAbsent(e.getValue().layer,k->new ArrayList<>()).add(e);
        for(Map.Entry<String,Integer> layer:counts.entrySet()){
            List<Map.Entry<String,Group>> rows=byLayer.getOrDefault(layer.getKey(),new ArrayList<>());
            if(rows.isEmpty())rows.add(new AbstractMap.SimpleEntry<>("",new Group(layer.getKey(),"","空图层")));
            for(Map.Entry<String,Group> row:rows){
                Group g=row.getValue();
                JCheckBox box=new JCheckBox(g.layer+"  ·  "+label(g.layer),g.reason.isEmpty());
                box.putClientProperty("html.disable",Boolean.TRUE);
                box.setEnabled(g.reason.isEmpty());
                if(box.isEnabled()){
                    boxes.put(row.getKey(),box);
                    box.addItemListener(e->update.run());
                }
                cell.gridy++;cell.gridx=0;cell.weightx=1;list.add(box,cell);
                cell.weightx=0;cell.gridx=1;
                JLabel type=new JLabel(g.type.isEmpty()?"—":label(g.type)+"  "+g.type);
                list.add(type,cell);
                cell.gridx=2;list.add(new JLabel(String.valueOf(g.count),SwingConstants.RIGHT),cell);
                cell.gridx=3;list.add(new JLabel(description(g)),cell);
            }
        }
        JButton all=new JButton("全选"),main=new JButton("仅主体"),none=new JButton("清空");
        all.addActionListener(e->boxes.values().forEach(b->b.setSelected(true)));
        main.addActionListener(e->boxes.forEach((key,b)->b.setSelected(primary(groups.get(key).layer))));
        none.addActionListener(e->boxes.values().forEach(b->b.setSelected(false)));
        JPanel bar=new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEADING));
        bar.add(all);bar.add(main);bar.add(none);bar.add(summary);
        options.add(bar,BorderLayout.NORTH);
        legacy.addItemListener(e->{
            boolean active=!legacy.isSelected();
            boxes.values().forEach(b->b.setEnabled(active));
            all.setEnabled(active);main.setEnabled(active);none.setEnabled(active);update.run();
        });
        update.run();
        JScrollPane scroll=new JScrollPane(list);
        scroll.getVerticalScrollBar().setUnitIncrement(Math.max(24,summary.getPreferredSize().height));
        java.awt.Rectangle screen=parent.getGraphicsConfiguration().getBounds();
        Dimension size=list.getPreferredSize();
        scroll.setPreferredSize(new Dimension(Math.min(screen.width*9/10,size.width+NativeDpi.px(116)),Math.min(screen.height-NativeDpi.px(236),size.height+NativeDpi.px(110))));
        options.add(scroll);
        JPanel foot=new JPanel(new BorderLayout());
        if(originalDxf||omitted>0)foot.add(legacy,BorderLayout.NORTH);
        foot.add(new JLabel("<html>"+(units==4?"图纸单位为毫米":"单位代码 "+units+"，按 1 单位 = 1 毫米处理")+"。文字使用系统字体描边，实心图元绘制外轮廓。<br>虚线和点画线按图纸线型分段，间隔处抬笔。请核对刀路预览。</html>"),BorderLayout.SOUTH);
        options.add(foot,BorderLayout.SOUTH);
        while(JOptionPane.showConfirmDialog(parent,options,"CAD 图层与单位",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)==JOptionPane.OK_OPTION){
            if(legacy.isSelected()){
                return filtered(null);
            }
            Set<String> selected=new HashSet<>();
            boxes.forEach((key,box)->{if(box.isSelected())selected.add(key);});
            if(!selected.isEmpty())return filtered(selected);
            JOptionPane.showMessageDialog(parent,"请至少选择一个图层。");
        }
        return null;
    }
    File filtered(Set<String> selected)throws IOException{
        Path out=dir.resolve(name);
        if(out.getFileName().toString().equalsIgnoreCase("output.dxf"))out=dir.resolve("filtered-output.dxf");
        try(BufferedWriter w=Files.newBufferedWriter(out,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW)){
            boolean keep=true;
            for(int i=0;i<lines.size();i+=2){
                if(i+1>=lines.size()){if(lines.get(i).trim().isEmpty())break;throw new IOException("DXF 组码不完整");}
                if(i>=start&&i<end&&code(i,"0"))keep=selected==null||selected.contains(layers.get(i));
                if(keep&&converted.containsKey(i)&&(selected!=null||patterned.contains(i))){
                    w.write(converted.get(i));keep=false;
                }
                if(i==end)keep=true;
                if(keep){w.write(lines.get(i));w.newLine();w.write(lines.get(i+1));w.newLine();}
            }
        }
        out.toFile().deleteOnExit();
        return out.toFile();
    }
    // Use a detached tab so invalid geometry cannot replace a previous job.
    static java.util.List<?> paths(Object app,Object tab,File file)throws Exception{
        Class<?> type=tab.getClass();
        Object probe=type.getConstructor(app.getClass()).newInstance(app);
        type.getMethod("setFile",File.class).invoke(probe,file);
        java.lang.reflect.Field slider=type.getSuperclass().getDeclaredField("sliderSimplify");
        slider.setAccessible(true);
        Class<?> util=Class.forName("com.kenjoy.kenjoycnc.L");
        float tolerance=(Float)util.getMethod("a",JSlider.class,float.class,float.class,boolean.class)
            .invoke(null,slider.get(tab),0.01f,5f,false);
        Object svg=type.getMethod("getSVG").invoke(probe);
        if(svg==null)throw new IOException("图纸解析失败");
        java.util.List<?> result=(java.util.List<?>)Class.forName("com.kenjoy.kenjoycnc.g.i")
            .getMethod("a",type.getMethod("getSVG").getReturnType(),float.class,boolean.class)
            .invoke(null,svg,tolerance,true);
        boolean drawable=false;
        for(Object path:result){
            float[] coords=(float[])path.getClass().getMethod("a").invoke(path);
            for(float value:coords)if(!Float.isFinite(value))throw new IOException("图纸坐标无效");
            if(coords.length>=4)drawable=true;
        }
        if(!drawable)throw new IOException("所选图层没有可绘制的路径");
        return result;
    }
    static void apply(Object canvas,Object tab,java.util.List<?> paths)throws Exception{
        java.lang.reflect.Field scale=Class.forName("com.kenjoy.kenjoycnc.processTabs.BaseTab").getDeclaredField("scale");
        scale.setAccessible(true);
        // Match SvgTab.processSVG float arithmetic for identical initial and updated paths.
        java.lang.reflect.Field internal=scale.getDeclaringClass().getDeclaredField("internalScale");
        internal.setAccessible(true);
        float factor=mmPerPixel()*scale.getFloat(tab)*internal.getFloat(tab);
        Class.forName("com.kenjoy.kenjoycnc.L").getMethod("a",java.util.List.class,float.class,float.class)
            .invoke(null,paths,factor,-factor);
        canvas.getClass().getMethod("a",java.util.List.class).invoke(canvas,paths);
    }
    static void frontView(Object canvas)throws Exception{
        Class<?> point=Class.forName("javax.vecmath.Point3d");
        canvas.getClass().getMethod("a",point).invoke(canvas,point.newInstance());
        // The renderer caches the projected Y axis separately for panning.
        java.lang.reflect.Field axis=canvas.getClass().getDeclaredField("C");
        axis.setAccessible(true);
        Object vector=axis.get(canvas);
        vector.getClass().getMethod("set",double.class,double.class,double.class).invoke(vector,0d,1d,0d);
    }
    private static float mmPerPixel()throws Exception{
        Class<?> settings=Class.forName("com.kenjoy.kenjoycnc.model.Settings");
        int dpi=settings.getField("dpi").getInt(settings.getMethod("getInst").invoke(null));
        if(dpi<=0)throw new IOException("无效的处理分辨率");
        return 1f/dpi*25.4f;
    }
    static void configure(Object tab)throws Exception{
        java.lang.reflect.Field scale=Class.forName("com.kenjoy.kenjoycnc.processTabs.BaseTab").getDeclaredField("internalScale");
        scale.setAccessible(true);scale.setFloat(tab,1f/mmPerPixel());
    }
}
