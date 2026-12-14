package com.kenjoy.uitrial;

import java.io.IOException;
import java.util.*;

/** Convert simple DXF linetype patterns to separate pen-down strokes before preview and export. */
final class CadLineTypes {
    private final Map<String,String> layers=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String,double[]> patterns=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final List<String> data;
    private double global=1;
    private int strokes;

    CadLineTypes(List<String> lines,int end){
        data=lines;
        for(int i=0;i+3<end;i+=2){
            if(key(i,9)&&val(i).equals("$LTSCALE"))global=number(i+2);
            if(!key(i,0))continue;
            boolean layer=val(i).equals("LAYER");
            if(!layer&&!val(i).equals("LTYPE"))continue;
            String name=null,style="CONTINUOUS";
            List<Double> pattern=new ArrayList<>();
            boolean simple=true;
            for(int j=i+2;j<end&&!key(j,0);j+=2){
                if(key(j,2))name=val(j);
                if(key(j,6))style=val(j);
                if(key(j,49))pattern.add(number(j));
                if(key(j,74)&&number(j)!=0)simple=false;
            }
            if(name==null)continue;
            if(layer)layers.put(name,style);
            else if(!pattern.isEmpty())patterns.put(name,simple?pattern.stream().mapToDouble(Double::doubleValue).toArray():new double[0]);
        }
    }
    private boolean key(int i,int n){return data.get(i).trim().equals(Integer.toString(n));}
    private String val(int i){return data.get(i+1).trim();}
    private double number(int i){
        double d=Double.parseDouble(val(i));
        if(!Double.isFinite(d))throw new IllegalArgumentException();
        return d;
    }
    private static final class Edge {
        final double x,y,u,v,r,a,sweep,len;
        Edge(double x,double y,double u,double v,double r,double a,double sweep){
            this.x=x;this.y=y;this.u=u;this.v=v;this.r=r;this.a=a;this.sweep=sweep;
            len=r==0?Math.hypot(u-x,v-y):Math.abs(sweep)*r;
            if(!Double.isFinite(len))throw new IllegalArgumentException();
        }
        static Edge from(double[] p,double[] q){
            double b=p[2];
            if(b==0)return new Edge(p[0],p[1],q[0],q[1],0,0,0);
            double k=(1-b*b)/(4*b),x=(p[0]+q[0])/2-(q[1]-p[1])*k,y=(p[1]+q[1])/2+(q[0]-p[0])*k;
            return new Edge(x,y,0,0,Math.hypot(p[0]-x,p[1]-y),Math.atan2(p[1]-y,p[0]-x),4*Math.atan(b));
        }
        void point(StringBuilder out,double t){
            double px=r==0?x+(u-x)*t:x+r*Math.cos(a+sweep*t);
            double py=r==0?y+(v-y)*t:y+r*Math.sin(a+sweep*t);
            out.append("10\n").append(px).append("\n20\n").append(py).append('\n');
        }
    }

    String expand(int first,int end,String type,String layer)throws IOException{
        String style="BYLAYER";
        double scale=global;
        for(int j=first+2;j<end;j+=2){
            if(key(j,6))style=val(j);
            if(key(j,48))scale*=number(j);
        }
        if(style.equalsIgnoreCase("BYLAYER"))style=layers.get(layer);
        if(style==null||style.equalsIgnoreCase("CONTINUOUS")||style.equalsIgnoreCase("BYBLOCK"))return null;
        double[] pat=patterns.get(style);
        if(pat==null||pat.length==0||scale<=0||!Double.isFinite(scale))throw new IllegalArgumentException();
        double period=0;
        boolean gaps=false;
        for(double d:pat){period+=Math.abs(d)*scale;gaps|=d<0;}
        if(!gaps)return null;
        if(period<=0||pat[0]<0||!Double.isFinite(period))throw new IllegalArgumentException();
        List<double[]> vertices=new ArrayList<>();
        int flags=0;
        double x=0,y=0,u=0,v=0,r=0,start=0,stop=360;
        for(int j=first+2;j<end;j+=2){
            if(key(j,10)){x=number(j);vertices.add(new double[]{x,0,0});}
            if(key(j,20)){y=number(j);if(!vertices.isEmpty())vertices.get(vertices.size()-1)[1]=y;}
            if(key(j,11))u=number(j);
            if(key(j,21))v=number(j);
            if(key(j,40))r=number(j);
            if(key(j,42)&&!vertices.isEmpty())vertices.get(vertices.size()-1)[2]=number(j);
            if(key(j,50))start=number(j);
            if(key(j,51))stop=number(j);
            if(key(j,70))flags=(int)number(j);
        }
        List<Edge> edges=new ArrayList<>();
        switch(type){
            case "LINE":edges.add(new Edge(x,y,u,v,0,0,0));break;
            case "CIRCLE":case "ARC":
                if(r<=0)throw new IllegalArgumentException();
                if(stop<=start)stop+=360;
                edges.add(new Edge(x,y,0,0,r,Math.toRadians(start),Math.toRadians(stop-start)));break;
            case "LWPOLYLINE":
                if(vertices.size()<2)throw new IllegalArgumentException();
                if((flags&1)!=0)vertices.add(vertices.get(0));
                for(int i=1;i<vertices.size();i++)edges.add(Edge.from(vertices.get(i-1),vertices.get(i)));
                break;
            default:return null;
        }
        StringBuilder out=new StringBuilder();
        if((flags&128)!=0)split(edges,pat,period,scale,layer,out);
        else for(Edge edge:edges)split(Collections.singletonList(edge),pat,period,scale,layer,out);
        if(out.length()==0)throw new IllegalArgumentException();
        return out.toString();
    }

    private void split(List<Edge> edges,double[] pat,double period,double scale,String layer,StringBuilder out)throws IOException{
        double length=0;
        for(Edge e:edges)length+=e.len;
        if(length<1e-8)return;
        // DXF A alignment centres whole repetitions and distributes the remainder to the ends.
        int cycles=(int)Math.floor(length/period+1e-10);
        if((long)cycles*pat.length>40000)throw new IOException("线型过密，请检查线型比例");
        double cap=(length-cycles*period+pat[0]*scale)/2;
        double pos=0,base=0;
        int edgeIndex=0;
        for(int i=0;i<=cycles*pat.length;i++){
            double d=pat[i%pat.length]*scale;
            double next=i==cycles*pat.length?length:pos+(i==0?cap:Math.abs(d));
            if(d>=0){
                // A zero-length DXF dot needs a finite mark to survive path simplification.
                double from=d==0&&i>0&&i<cycles*pat.length?Math.max(0,pos-.02):pos;
                double to=next==from?Math.min(length,from+.04):next;
                while(edgeIndex<edges.size()&&base+edges.get(edgeIndex).len<=from){
                    base+=edges.get(edgeIndex++).len;
                }
                for(int j=edgeIndex;j<edges.size()&&base<to;j++){
                    Edge e=edges.get(j);
                    double l=Math.max(base,from),h=Math.min(base+e.len,to);
                    if(h-l>1e-7){
                        if(++strokes>20000||out.length()>4000000)throw new IOException("分段过多，请减少图元或调整线型比例");
                        int n=e.r==0?1:Math.max(1,(int)Math.ceil((h-l)/Math.sqrt(.08*e.r)));
                        if(n>10000)throw new IOException("圆弧分段过多");
                        out.append("0\nLWPOLYLINE\n100\nAcDbEntity\n8\n").append(layer)
                           .append("\n6\nCONTINUOUS\n100\nAcDbPolyline\n90\n").append(n+1).append("\n70\n0\n");
                        for(int k=0;k<=n;k++)e.point(out,((l-base)+(h-l)*k/n)/e.len);
                    }
                    if(base+e.len>=to)break;
                    base+=e.len;edgeIndex++;
                }
            }
            pos=next;
        }
    }
}
