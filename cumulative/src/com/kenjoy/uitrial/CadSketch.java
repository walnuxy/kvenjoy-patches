package com.kenjoy.uitrial;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.ArrayList;
import javax.swing.*;

/** Small millimetre sketch pad. Geometry and DXF export use the same model. */
final class CadSketch extends JPanel {
    private final ArrayList<ShapeEntry> shapes=new ArrayList<>();
    private final JComboBox<String> tool=new JComboBox<>(new String[]{"直线","矩形","圆"});
    private final JLabel status=new JLabel("拖动绘图，自动吸附到 1 mm 网格");
    private final JTextField coords=new JTextField(18);
    private final Board board=new Board();
    private static final int W=200,H=120;
    private static final class ShapeEntry {
        final int type,x,y,u,v;
        ShapeEntry(int t,Point a,Point b){type=t;x=a.x;y=a.y;u=b.x;v=b.y;}
        int radius(){return (int)Math.round(Math.hypot(u-x,v-y));}
        boolean valid(){
            if(type==2){int r=radius();return r>0&&x>=r&&x+r<=W&&y>=r&&y+r<=H;}
            return type==1?x!=u&&y!=v:x!=u||y!=v;
        }
        void paint(Graphics2D g){
            if(type==0)g.drawLine(x,y,u,v);
            if(type==1)g.drawRect(Math.min(x,u),Math.min(y,v),Math.abs(u-x),Math.abs(v-y));
            if(type==2){int r=radius();g.drawOval(x-r,y-r,2*r,2*r);}
        }
        void line(StringBuilder s,int a,int b,int c,int d){
            s.append("0\nLINE\n8\n0\n10\n").append(a).append("\n20\n").append(b).append("\n11\n").append(c).append("\n21\n").append(d).append('\n');
        }
        void write(StringBuilder s){
            if(type==0)line(s,x,y,u,v);
            if(type==1){line(s,x,y,u,y);line(s,u,y,u,v);line(s,u,v,x,v);line(s,x,v,x,y);}
            if(type==2)s.append("0\nCIRCLE\n8\n0\n10\n").append(x).append("\n20\n").append(y).append("\n40\n").append(radius()).append('\n');
        }
    }
    private final class Board extends JPanel {
        Point anchor,tip;
        double scale(){return Math.min((getWidth()-24.0)/W,(getHeight()-24.0)/H);}
        Point mm(MouseEvent e){
            return new Point(Math.max(0,Math.min(W,(int)Math.round((e.getX()-12)/scale()))),
                Math.max(0,Math.min(H,(int)Math.round((getHeight()-12-e.getY())/scale()))));
        }
        Board(){
            setPreferredSize(new Dimension(624,384));
            setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
            MouseAdapter drag=new MouseAdapter(){
                public void mousePressed(MouseEvent e){if(SwingUtilities.isLeftMouseButton(e))anchor=tip=mm(e);}
                public void mouseDragged(MouseEvent e){if(anchor!=null){tip=mm(e);status.setText(anchor.x+", "+anchor.y+"  →  "+tip.x+", "+tip.y+" mm");repaint();}}
                public void mouseReleased(MouseEvent e){if(anchor!=null){append(anchor,mm(e));anchor=tip=null;repaint();}}
            };
            addMouseListener(drag);addMouseMotionListener(drag);
        }
        protected void paintComponent(Graphics graphics){
            super.paintComponent(graphics);
            Graphics2D g=(Graphics2D)graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.translate(12,getHeight()-12);g.scale(scale(),-scale());
            g.setStroke(new BasicStroke((float)(1/scale())));g.setColor(new Color(105,138,160,85));
            for(int i=0;i<=W;i+=10)g.drawLine(i,0,i,H);
            for(int i=0;i<=H;i+=10)g.drawLine(0,i,W,i);
            g.setColor(getForeground());g.setStroke(new BasicStroke((float)(1.6/scale())));
            for(ShapeEntry shape:shapes)shape.paint(g);
            if(anchor!=null){g.setColor(new Color(53,157,220));new ShapeEntry(tool.getSelectedIndex(),anchor,tip).paint(g);}
            g.dispose();
        }
    }
    void append(Point a,Point b){
        ShapeEntry shape=new ShapeEntry(tool.getSelectedIndex(),a,b);
        if(!shape.valid()){status.setText("尺寸为零或超出绘图区");return;}
        shapes.add(shape);status.setText("已绘制 "+shapes.size()+" 个图形");board.repaint();
    }
    CadSketch(){
        super(new BorderLayout(4,6));
        JPanel top=new JPanel(),bottom=new JPanel(new BorderLayout());
        JButton undo=new JButton("撤销"),add=new JButton("添加");
        undo.addActionListener(e->{if(!shapes.isEmpty())shapes.remove(shapes.size()-1);board.repaint();status.setText("剩余 "+shapes.size()+" 个图形");});
        add.addActionListener(e->{
            try{
                String[] parts=coords.getText().trim().split("[,，\\s]+");
                if(parts.length!=4)throw new IllegalArgumentException();
                int[] n=new int[4];
                for(int i=0;i<4;i++){n[i]=Integer.parseInt(parts[i]);if(n[i]<0||n[i]>(i%2==0?W:H))throw new IllegalArgumentException();}
                append(new Point(n[0],n[1]),new Point(n[2],n[3]));
            }catch(IllegalArgumentException bad){status.setText("请输入两个点的整数坐标，例如 10,10,80,50");}
        });
        top.add(tool);top.add(new JLabel("X1, Y1, X2, Y2"));top.add(coords);top.add(add);top.add(undo);
        bottom.add(status);bottom.add(new JLabel("200 × 120 mm  ·  每格 10 mm"),BorderLayout.EAST);
        add(top,BorderLayout.NORTH);add(board);add(bottom,BorderLayout.SOUTH);
        tool.addActionListener(e->status.setText(tool.getSelectedIndex()==2?"从圆心拖到圆周，半径取整毫米":"拖动绘图，自动吸附到 1 mm 网格"));
    }
    String dxf(){
        StringBuilder s=new StringBuilder("0\nSECTION\n2\nHEADER\n9\n$INSUNITS\n70\n4\n0\nENDSEC\n0\nSECTION\n2\nENTITIES\n");
        for(ShapeEntry shape:shapes)shape.write(s);
        return s.append("0\nENDSEC\n0\nEOF\n").toString();
    }
    File showDrawing(Component parent)throws IOException{
        for(;;){
            int choice=JOptionPane.showOptionDialog(parent,this,"CAD 绘图",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,new String[]{"生成预览","另存 DXF","关闭"},null);
            if(choice<0||choice==2)return null;
            if(shapes.isEmpty()){status.setText("请先绘制图形");continue;}
            if(choice==0){
                File temp=File.createTempFile("sketch-",".dxf");temp.deleteOnExit();
                Files.write(temp.toPath(),dxf().getBytes(StandardCharsets.US_ASCII));return temp;
            }
            JFileChooser chooser=new JFileChooser();
            chooser.setSelectedFile(new File("绘图.dxf"));
            if(chooser.showSaveDialog(parent)!=JFileChooser.APPROVE_OPTION)continue;
            File dest=chooser.getSelectedFile();
            if(!dest.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".dxf"))dest=new File(dest+".dxf");
            if(dest.exists()&&JOptionPane.showConfirmDialog(parent,"覆盖已有文件？","另存 DXF",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)continue;
            Files.write(dest.toPath(),dxf().getBytes(StandardCharsets.US_ASCII));status.setText("已保存 "+dest.getName());
        }
    }
}
