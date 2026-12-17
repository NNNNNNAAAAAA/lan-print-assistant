package cn.lanprint.assistant;

import org.json.JSONObject;

/** Physical dimensions are stored in tenths of a millimetre. Both heads use 8 dots/mm. */
final class LabelSpec {
    static final String DESKTOP="XP-420B", MOBILE="XP-P326B";
    static final String[] MODELS={DESKTOP,MOBILE};
    static final String[] TURNS={"自动适配方向","原方向","顺时针 90°","旋转 180°","顺时针 270°"};
    final String model;
    final int width, height, gap, margin, turn;
    final boolean fill;

    LabelSpec(String model,int width,int height,int gap,int margin,int turn,boolean fill) {
        this.model=model;
        if(!DESKTOP.equals(model)&&!MOBILE.equals(model)) throw new IllegalArgumentException("请选择芯烨型号");
        if(width<minWidth()||width>maxWidth()||height<100||height>maxHeight())
            throw new IllegalArgumentException(limits());
        if(gap<0||gap>254) throw new IllegalArgumentException("间隙范围为 0–25.4 mm，连续纸填 0");
        if(margin<0||2*margin+10>Math.min(Math.min(width,maxPrint()),height))
            throw new IllegalArgumentException("边距过大，请为内容保留至少 1 mm");
        if(turn<0||turn>=TURNS.length) throw new IllegalArgumentException("方向无效");
        this.width=width; this.height=height; this.gap=gap; this.margin=margin;
        this.turn=turn; this.fill=fill;
    }

    static LabelSpec defaults(String model) {
        boolean large=DESKTOP.equals(model);
        return new LabelSpec(model,large?1000:600,large?1500:400,20,10,0,false);
    }
    boolean large(){return DESKTOP.equals(model);}
    int minWidth(){return large()?254:200;}
    int maxWidth(){return large()?1160:760;}
    int maxPrint(){return large()?1080:720;}
    int maxHeight(){return large()?17780:5080;}
    int paperDots(){return dots(width);}
    int printDots(){return dots(Math.min(width,maxPrint()));}
    int rows(){return dots(height);}
    static int dots(int value){return (value*8+5)/10;}
    static String mm(int value){return Integer.toString(value/10)+(value%10==0?"":"."+value%10);}
    static int parse(String value){
        String s=value.trim().replace(',','.');
        if(!s.matches("[0-9]{1,4}(\\.[0-9])?")) throw new IllegalArgumentException("请输入毫米数，最多一位小数");
        int point=s.indexOf('.');
        return point<0?Integer.parseInt(s)*10:Integer.parseInt(s.substring(0,point))*10+s.charAt(point+1)-'0';
    }
    String limits(){
        return "纸宽 "+mm(minWidth())+"–"+mm(maxWidth())+" mm，纸高 10–"+mm(maxHeight())
                +" mm。超过 "+mm(maxPrint())+" mm 的宽度只在中间可印区排版。";
    }
    String size(){return mm(width)+" × "+mm(height)+" mm";}
    String summary(){
        return size()+" · "+(gap==0?"连续纸":"间隙 "+mm(gap)+" mm")+"\n边距 "+mm(margin)
                +" mm · "+TURNS[turn]+" · "+(fill?"铺满裁切":"完整居中");
    }
    JSONObject json() throws Exception {
        return new JSONObject().put("width",width).put("height",height).put("gap",gap)
                .put("margin",margin).put("turn",turn).put("fill",fill);
    }
    static LabelSpec load(String model,JSONObject obj) throws Exception {
        return new LabelSpec(model,obj.getInt("width"),obj.getInt("height"),obj.getInt("gap"),
                obj.getInt("margin"),obj.getInt("turn"),obj.getBoolean("fill"));
    }
}
