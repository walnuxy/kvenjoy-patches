package com.kenjoy.uitrial;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.geom.*;

import java.util.*;

/** Convert additional planar DXF entities to paths in the drawing's own coordinates. */
final class CadGeometry {
    private final Map<Integer,String> fields=new HashMap<>();
    private final String layer;
    private final StringBuilder result=new StringBuilder();
    private static final Font FONT=new Font("Dialog",Font.PLAIN,1000);
    private static final FontRenderContext FRC=new FontRenderContext(null,true,true);

    CadGeometry(List<String> data,int first,int end,String layer){
        this.layer=layer;
        for(int i=first;i<end;i+=2)fields.put(Integer.parseInt(data.get(i).trim()),data.get(i+1));
        switch(fields.get(0).trim()){
            case "TEXT": text();break;
            case "SOLID": solid();break;
            case "HATCH": hatch(data,first,end);break;
            default:throw new IllegalArgumentException();
        }
    }
    String paths(){return result.toString();}
    private double num(int code,double fallback){
        if(!fields.containsKey(code))return fallback;
        double v=Double.parseDouble(fields.get(code).trim());
        if(!Double.isFinite(v))throw new IllegalArgumentException();
        return v;
    }
    private double num(int code){
        if(!fields.containsKey(code))throw new IllegalArgumentException();
        return num(code,0);
    }
    private void poly(List<Point2D.Double> points,boolean closed){
        int n=points.size();
        if(closed&&n>1&&points.get(0).distanceSq(points.get(n-1))<1e-16)n--;
        if(n<2)return;
        if(result.length()>2000000)throw new IllegalArgumentException();
        result.append("0\nLWPOLYLINE\n100\nAcDbEntity\n8\n").append(layer)
              .append("\n100\nAcDbPolyline\n90\n").append(n).append("\n70\n").append(closed?1:0).append('\n');
        for(int i=0;i<n;i++){
            Point2D.Double p=points.get(i);
            if(!Double.isFinite(p.x)||!Double.isFinite(p.y))throw new IllegalArgumentException();
            result.append("10\n").append(p.x).append("\n20\n").append(p.y).append('\n');
        }
    }
    private void solid(){
        List<Point2D.Double> pts=new ArrayList<>();
        for(int k:new int[]{0,1,3,2}){
            if(k==3&&!fields.containsKey(13))continue;
            if(num(30+k,0)!=0)throw new IllegalArgumentException();
            Point2D.Double p=new Point2D.Double(num(10+k),num(20+k));
            if(pts.isEmpty()||!p.equals(pts.get(pts.size()-1)))pts.add(p);
        }
        poly(pts,true);
    }
    private void text(){
        String value=fields.getOrDefault(1,"").replaceAll("(?i)%%c","Ø").replaceAll("(?i)%%d","°").replaceAll("(?i)%%p","±");
        int h=(int)num(72,0),v=(int)num(73,0);
        if(value.length()>2048||value.trim().isEmpty()||FONT.canDisplayUpTo(value)!=-1||h>2||v>3||num(71,0)!=0||num(40)<=0)
            throw new IllegalArgumentException();
        Path2D path=new Path2D.Double(FONT.createGlyphVector(FRC,value).getOutline());
        Rectangle2D b=path.getBounds2D();
        double cap=FONT.createGlyphVector(FRC,"H").getVisualBounds().getHeight();
        double scale=num(40)/cap;
        boolean aligned=h!=0||v!=0;
        AffineTransform tr=AffineTransform.getTranslateInstance(num(aligned?11:10),num(aligned?21:20));
        tr.rotate(Math.toRadians(num(50,0)));
        tr.shear(Math.tan(Math.toRadians(num(51,0))),0);
        tr.scale(scale*num(41,1),-scale);
        tr.translate(h==1?-b.getCenterX():h==2?-b.getMaxX():0,
                     v==1?-b.getMaxY():v==2?-b.getCenterY():v==3?-b.getMinY():0);
        List<Point2D.Double> pts=new ArrayList<>();
        double[] xy=new double[6];
        for(PathIterator it=path.getPathIterator(tr,Math.max(.01,num(40)/180));!it.isDone();it.next()){
            int kind=it.currentSegment(xy);
            if(kind==PathIterator.SEG_CLOSE){poly(pts,true);pts.clear();}
            else {if(kind==PathIterator.SEG_MOVETO){poly(pts,false);pts.clear();}pts.add(new Point2D.Double(xy[0],xy[1]));}
        }
        poly(pts,false);
    }
    private void hatch(List<String> data,int first,int end){
        // One straight-edged polyline loop and one family of continuous parallel lines.
        if(num(91)!=1||((int)num(92)&2)==0||num(72)!=0||num(73)!=1||num(78)!=1||num(79)!=0||num(70)!=0)
            throw new IllegalArgumentException();
        double a=Math.toRadians(num(53)),c=Math.cos(a),s=Math.sin(a);
        double dx=num(43),dy=num(44),step=Math.abs(-s*num(45)+c*num(46));
        List<Point2D.Double> pts=new ArrayList<>();
        double lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY;
        boolean loop=false;
        for(int i=first;i<end;i+=2){
            String code=data.get(i).trim();
            if(code.equals("93"))loop=true;
            if(code.equals("97"))break;
            if(!loop||!code.equals("10"))continue;
            if(i+3>=end||!data.get(i+2).trim().equals("20"))throw new IllegalArgumentException();
            double x=Double.parseDouble(data.get(i+1))-dx,y=Double.parseDouble(data.get(i+3))-dy;
            double u=x*c+y*s,v=-x*s+y*c;
            pts.add(new Point2D.Double(u,v));lo=Math.min(lo,v);hi=Math.max(hi,v);
        }
        if(pts.size()<3||pts.size()!=num(93)||step<=0||!Double.isFinite(hi-lo)||(hi-lo)/step*pts.size()>2000000)
            throw new IllegalArgumentException();
        double start=Math.ceil(lo/step)*step;
        for(int k=0;k<=(hi-lo)/step+1;k++){
            double y=start+k*step;
            List<Double> xs=new ArrayList<>();
            Point2D.Double p=pts.get(pts.size()-1);
            for(Point2D.Double q:pts){
                if((p.y>y)!=(q.y>y))xs.add(p.x+(q.x-p.x)*(y-p.y)/(q.y-p.y));
                p=q;
            }
            Collections.sort(xs);
            for(int i=1;i<xs.size();i+=2){
                double l=xs.get(i-1),r=xs.get(i);
                if(r-l>1e-7)poly(Arrays.asList(new Point2D.Double(dx+c*l-s*y,dy+s*l+c*y),
                    new Point2D.Double(dx+c*r-s*y,dy+s*r+c*y)),false);
            }
        }
    }
}

