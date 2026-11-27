package arcade;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.function.Consumer;
import javax.imageio.ImageIO;

/** Draws every sprite sheet in assets/sprites pixel by pixel. Regenerate: sh run.sh --gen-assets */
public final class AssetGen {
    private AssetGen() {}
    static final int INK=rgb(24,40,72), WHITE=rgb(255,255,255), GLOW=rgb(126,240,255), SCREEN=rgb(24,38,70);
    static final int METAL=rgb(176,190,210), BLUE=rgb(44,150,244), PURPLE=rgb(170,96,240), RED=rgb(240,84,84), GOLD=rgb(250,196,64);

    static int rgb(int r,int g,int b){return 0xFF000000|r<<16|g<<8|b;}
    static int alpha(int c,int a){return (c&0xFFFFFF)|a<<24;}
    static int mix(int a,int b,double t){
        int r=(int)Math.round((a>>16&255)*(1-t)+(b>>16&255)*t),g=(int)Math.round((a>>8&255)*(1-t)+(b>>8&255)*t),bl=(int)Math.round((a&255)*(1-t)+(b&255)*t);
        return rgb(r,g,bl);
    }

    /** ARGB pixel grid. Shapes are masks so that fills, bevels and intersections stay pixel exact. */
    static final class Canvas {
        final int w,h;final int[] px;
        Canvas(int w,int h){this.w=w;this.h=h;px=new int[w*h];}
        boolean in(int x,int y){return x>=0&&y>=0&&x<w&&y<h;}
        void set(int x,int y,int c){
            if(!in(x,y))return;int a=c>>>24,i=y*w+x;
            if(a==255||px[i]>>>24==0){px[i]=c;return;}
            double sa=a/255.0,da=(px[i]>>>24)/255.0*(1-sa),oa=sa+da;int d=px[i],out=(int)Math.round(oa*255)<<24;
            for(int s=0;s<24;s+=8)out|=(int)Math.round(((c>>s&255)*sa+(d>>s&255)*da)/oa)<<s;
            px[i]=out;
        }
        void clear(int x,int y){if(in(x,y))px[y*w+x]=0;}
        void rect(int x,int y,int rw,int rh,int c){for(int j=y;j<y+rh;j++)for(int i=x;i<x+rw;i++)set(i,j,c);}
        boolean[] rr(int x,int y,int rw,int rh,int r){
            boolean[] m=new boolean[w*h];
            for(int j=Math.max(0,y);j<Math.min(h,y+rh);j++)for(int i=Math.max(0,x);i<Math.min(w,x+rw);i++){
                double cx=i+.5<x+r?x+r:i+.5>x+rw-r?x+rw-r:i+.5,cy=j+.5<y+r?y+r:j+.5>y+rh-r?y+rh-r:j+.5,dx=i+.5-cx,dy=j+.5-cy;
                m[j*w+i]=dx*dx+dy*dy<=r*r;
            }
            return m;
        }
        boolean[] ell(double cx,double cy,double rx,double ry){
            boolean[] m=new boolean[w*h];
            for(int j=0;j<h;j++)for(int i=0;i<w;i++){double dx=(i+.5-cx)/rx,dy=(j+.5-cy)/ry;m[j*w+i]=dx*dx+dy*dy<=1;}
            return m;
        }
        boolean[] below(boolean[] m,int y){boolean[] o=new boolean[w*h];for(int i=y*w;i<w*h;i++)o[i]=m[i];return o;}
        static boolean[] and(boolean[] a,boolean[] b){boolean[] o=new boolean[a.length];for(int i=0;i<a.length;i++)o[i]=a[i]&&b[i];return o;}
        void fill(boolean[] m,int c){for(int i=0;i<m.length;i++)if(m[i])set(i%w,i/w,c);}
        boolean at(boolean[] m,int x,int y){return in(x,y)&&m[y*w+x];}
        /** Fill with a lit top-left edge and a shaded bottom-right edge, d pixels deep. */
        void bevel(boolean[] m,int base,int d){
            int light=mix(base,WHITE,.4),dark=mix(base,INK,.32);
            for(int j=0;j<h;j++)for(int i=0;i<w;i++)if(m[j*w+i]){
                boolean lit=!at(m,i,j-d)||!at(m,i-d,j),shade=!at(m,i,j+d)||!at(m,i+d,j);
                set(i,j,lit==shade?base:lit?light:dark);
            }
        }
        void line(int x0,int y0,int x1,int y1,int c,int t){
            int dx=Math.abs(x1-x0),dy=-Math.abs(y1-y0),sx=x0<x1?1:-1,sy=y0<y1?1:-1,e=dx+dy;
            while(true){rect(x0,y0,t,t,c);if(x0==x1&&y0==y1)return;int e2=2*e;if(e2>=dy){e+=dy;x0+=sx;}if(e2<=dx){e+=dx;y0+=sy;}}
        }
        void outline(int c){
            int[] src=px.clone();
            for(int j=0;j<h;j++)for(int i=0;i<w;i++)if(src[j*w+i]>>>24==0)
                for(int[] n:new int[][]{{1,0},{-1,0},{0,1},{0,-1}})if(in(i+n[0],j+n[1])&&src[(j+n[1])*w+i+n[0]]>>>24>=128){px[j*w+i]=c;break;}
        }
        void blit(Canvas s,int dx,int dy){for(int j=0;j<s.h;j++)for(int i=0;i<s.w;i++)if(s.px[j*s.w+i]>>>24!=0)set(i+dx,j+dy,s.px[j*s.w+i]);}
        Canvas flip(){Canvas o=new Canvas(w,h);for(int j=0;j<h;j++)for(int i=0;i<w;i++)o.px[j*w+w-1-i]=px[j*w+i];return o;}
        BufferedImage image(){BufferedImage img=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);img.setRGB(0,0,w,h,px,0,w);return img;}
    }
    /** Draws one body part on its own layer so it gets its own ink outline. */
    static void part(Canvas dst,Consumer<Canvas> draw){Canvas p=new Canvas(dst.w,dst.h);draw.accept(p);p.outline(INK);dst.blit(p,0,0);}

    // ---- 캐릭터 ----
    record Bot(String name,int w,int h,int outH,int headW,int headH,int headR,int bodyW,int head,int body,int limb,int foot,int accent,boolean packet){}
    static final Bot PACKET=new Bot("packet",48,64,100,32,27,7,18,rgb(62,160,238),rgb(228,238,248),rgb(86,104,140),rgb(52,66,100),rgb(255,112,92),true);
    static final Bot SOCKET=new Bot("socket",56,67,98,36,30,13,20,rgb(246,150,54),rgb(255,238,206),rgb(118,92,80),rgb(78,58,52),rgb(204,212,224),false);

    /** dir: 0 아래, 1 왼쪽, 2 오른쪽, 3 위. f: 걷기 6프레임, 0과 3은 선 자세. */
    static Canvas bot(Bot b,int dir,int f,boolean dead){
        if(dir==2)return bot(b,1,f,dead).flip();
        Canvas c=new Canvas(b.w,b.h);
        int mid=b.w/2,base=b.h-3,legTop=base-8,bob=f%3==0?0:1,bodyY=legTop-12-bob,headY=bodyY-b.headH+2,half=b.bodyW/2;
        if(dir==1){
            int d=new int[]{0,2,4,0,-2,-4}[f];
            if(!b.packet)tail(c,mid+5,bodyY,1);
            leg(c,mid-3+d,legTop,d>0?d/2:0,mix(b.limb,INK,.3),mix(b.foot,INK,.3),-2);
            leg(c,mid-3-d,legTop,d<0?-d/2:0,b.limb,b.foot,-2);
            part(c,p->p.bevel(p.rr(mid-7,bodyY,14,14,4),b.body,1));
            part(c,p->{p.bevel(p.rr(mid-2+d/2,bodyY+3,4,9,2),b.head,1);p.rect(mid-2+d/2,bodyY+9,4,3,b.limb);});
        }else{
            int liftL=new int[]{0,2,3,0,0,0}[f],liftR=new int[]{0,0,0,0,2,3}[f],swing=new int[]{0,-1,-2,0,1,2}[f];
            if(!b.packet&&dir==0)tail(c,mid+7,bodyY,1);
            leg(c,mid-7,legTop,liftL,b.limb,b.foot,-1);leg(c,mid+2,legTop,liftR,b.limb,b.foot,-1);
            part(c,p->{
                p.bevel(p.rr(mid-half-3,bodyY+2+swing,4,9,2),b.head,1);p.rect(mid-half-3,bodyY+8+swing,4,3,b.limb);
                p.bevel(p.rr(mid+half-1,bodyY+2-swing,4,9,2),b.head,1);p.rect(mid+half-1,bodyY+8-swing,4,3,b.limb);
            });
            part(c,p->{
                p.bevel(p.rr(mid-half,bodyY,b.bodyW,14,4),b.body,1);
                if(b.packet&&dir==0){p.rect(mid-3,bodyY+5,6,4,SCREEN);p.rect(mid-2,bodyY+6,4,2,dead?METAL:GOLD);}
                if(b.packet&&dir==3)for(int i=0;i<2;i++)p.rect(mid-4,bodyY+5+i*3,8,1,mix(b.body,INK,.3));
                if(!b.packet)p.rect(mid-half+1,bodyY+8,b.bodyW-2,2,b.head);
                if(!b.packet&&dir==0)p.rect(mid-2,bodyY+7,4,4,GOLD);
            });
            if(!b.packet&&dir==3)tail(c,mid-8,bodyY,-1);
        }
        head(c,b,dir,mid,headY,dead);
        return c;
    }
    static void leg(Canvas c,int x,int top,int lift,int limb,int foot,int toe){
        part(c,p->{p.rect(x,top,5,9-lift,limb);p.rect(x+toe,top+6-lift,7,3,foot);});
    }
    /** 소켓의 플러그 꼬리. sgn 방향으로 뻗는다. */
    static void tail(Canvas c,int x,int bodyY,int sgn){
        int px=sgn>0?x+6:x-10;
        part(c,p->{p.line(x,bodyY+10,x+7*sgn,bodyY+5,rgb(92,76,72),2);p.rect(px+1,bodyY-3,1,3,METAL);p.rect(px+3,bodyY-3,1,3,METAL);p.rect(px,bodyY,5,5,SOCKET.accent);p.rect(px,bodyY,5,1,WHITE);});
    }
    static void cross(Canvas p,int x,int y,int n,int c){for(int i=0;i<n;i++){p.set(x+i,y+i,c);p.set(x+n-1-i,y+i,c);}}
    static void head(Canvas c,Bot b,int dir,int mid,int y,boolean dead){
        int glow=dead?rgb(128,140,160):GLOW,side=dir==1?1:0,x=mid-b.headW/2-side,pink=rgb(255,150,150);
        if(b.packet){
            part(c,p->{p.rect(mid-1-side,y-6,2,7,METAL);p.bevel(p.rr(mid-3-side,y-11,6,6,3),dead?METAL:b.accent,1);});
            if(dir!=1)part(c,p->{p.rect(x-2,y+9,3,8,METAL);p.rect(x+b.headW-1,y+9,3,8,METAL);});
            part(c,p->{
                p.bevel(p.rr(x,y,b.headW,b.headH,b.headR),b.head,2);p.rect(x+6,y+3,5,1,mix(b.head,WHITE,.75));
                if(dir==0){
                    p.fill(p.rr(x+4,y+6,b.headW-8,15,3),SCREEN);
                    if(dead){cross(p,mid-8,y+11,5,glow);cross(p,mid+3,y+11,5,glow);}
                    else{p.rect(mid-7,y+10,3,6,glow);p.rect(mid+4,y+10,3,6,glow);p.rect(mid-2,y+17,4,1,glow);p.rect(mid-3,y+16,1,1,glow);p.rect(mid+2,y+16,1,1,glow);}
                }else if(dir==1){
                    p.fill(p.rr(x+2,y+6,16,15,3),SCREEN);p.rect(x+5,y+10,3,6,glow);p.rect(x+4,y+17,4,1,glow);
                }else{
                    p.fill(p.rr(x+6,y+7,b.headW-12,12,2),mix(b.head,INK,.3));
                    for(int i=0;i<3;i++)p.rect(x+9,y+9+i*3,b.headW-18,1,mix(b.head,WHITE,.25));
                }
            });
            if(dir==1)part(c,p->p.bevel(p.rr(x+21,y+9,6,8,2),METAL,1));
        }else{
            int lens=rgb(44,36,54),p1=dir==1?mid-7:mid-8,p2=dir==1?mid:mid+5;
            part(c,p->{p.rect(p1,y-5,3,7,b.accent);p.rect(p2,y-5,3,7,b.accent);p.rect(p1,y-5,1,7,WHITE);p.rect(p2,y-5,1,7,WHITE);});
            part(c,p->{
                boolean[] skull=p.rr(x,y,b.headW,b.headH,b.headR);
                p.bevel(skull,b.head,2);p.rect(x+9,y+3,6,1,mix(b.head,WHITE,.75));
                if(dir==0){
                    p.fill(p.rr(mid-12,y+7,24,18,8),b.body);p.fill(p.ell(mid,y+16,7,7),lens);
                    if(dead)cross(p,mid-3,y+13,6,glow);
                    else{p.fill(p.ell(mid,y+16,4,4),glow);p.rect(mid-1,y+15,2,2,lens);p.rect(mid-4,y+12,2,2,WHITE);}
                    p.rect(mid-11,y+18,2,2,pink);p.rect(mid+9,y+18,2,2,pink);
                }else if(dir==1){
                    p.fill(Canvas.and(skull,p.rr(x+1,y+7,17,18,8)),b.body);p.fill(p.ell(x+9,y+16,5,7),lens);
                    p.fill(p.ell(x+8,y+16,3,4),glow);p.rect(x+7,y+15,2,2,lens);p.rect(x+6,y+12,2,2,WHITE);p.rect(x+15,y+19,2,2,pink);
                }else{
                    p.fill(p.rr(mid-10,y+9,20,12,4),mix(b.head,INK,.25));for(int i=0;i<2;i++)p.rect(mid-6,y+12+i*4,12,1,mix(b.head,WHITE,.3));
                }
            });
        }
    }
    /** 탈락 11프레임: 합선(0~3), 무너짐(4~9), 잔해(10). 게임은 마지막 프레임을 잔상으로 쓴다. */
    static Canvas out(Bot b,int f){
        Canvas c=new Canvas(b.w,b.outH),body=bot(b,0,0,true);
        int top=b.outH-b.h,mid=b.w/2,base=b.outH-3,sink=f<4?0:new int[]{3,6,10,13,16,19,19}[f-4],jitter=f<4?(f%2==0?-1:1):0,headTop=top+b.h-3-20-b.headH+2+sink;
        for(int j=0;j<body.h;j++)for(int i=0;i<body.w;i++)if(body.px[j*body.w+i]>>>24!=0&&j+top+sink<=base)c.set(i+jitter,j+top+sink,body.px[j*body.w+i]);
        if(f>=6){int s=Math.min(f-6,3)*2;c.rect(mid-b.headW/2-5-s,base-1,2,2,METAL);c.rect(mid+b.headW/2+2+s,base-2,3,3,b.limb);}
        c.outline(INK);
        if(f==1||f==3)for(int i=0;i<c.px.length;i++)if(c.px[i]>>>24!=0&&c.px[i]!=INK)c.px[i]=mix(c.px[i],WHITE,.6);
        if(f<4)for(int s=-1;s<=1;s+=2){
            int x=mid+s*(b.headW/2+3)-(f%2)*s*2,y=headTop+2+f%2*9,spark=rgb(255,232,96);
            c.line(x,y,x+2*s,y+4,spark,1);c.line(x+2*s,y+4,x,y+4,spark,1);c.line(x,y+4,x+2*s,y+8,spark,1);
        }
        if(f>=5){int k=f-5;c.fill(c.ell(mid+4+k%2*2,headTop-6-k*6,3+k%2,3),alpha(rgb(214,220,230),180-k*22));c.fill(c.ell(mid-3,headTop-2-k*6,2,2),alpha(rgb(214,220,230),150-k*22));}
        return c;
    }

    // ---- 물풍선, 물방울, 아이템 ----
    static Canvas balloon(int f){
        Canvas c=new Canvas(44,41);int rx=new int[]{15,16,14}[f],ry=new int[]{14,13,15}[f],cy=38-ry,knot=mix(BLUE,INK,.35),shine=mix(BLUE,WHITE,.8);
        part(c,p->{p.rect(19,cy-ry-4,6,2,knot);p.rect(20,cy-ry-2,4,3,knot);});
        part(c,p->{p.bevel(p.ell(22,cy,rx,ry),BLUE,2);p.fill(p.ell(15,cy-6,4,3),shine);p.rect(11,cy-1,2,2,shine);});
        return c;
    }
    static Canvas bubble(int f){
        Canvas c=new Canvas(72,72);int wob=(int)Math.round(2*Math.sin(f*2*Math.PI/9)),rx=31+wob,ry=31-wob;
        boolean[] rim=c.ell(36,36,rx,ry),mid=c.ell(36,36,rx-2,ry-2),core=c.ell(36,36,rx-6,ry-6);
        for(int i=0;i<rim.length;i++)if(rim[i])c.px[i]=core[i]?alpha(rgb(120,205,255),105):mid[i]?alpha(rgb(150,222,255),175):rgb(218,247,255);
        c.fill(c.ell(24,21,7,4),alpha(WHITE,225));c.rect(15,28,3,3,alpha(WHITE,210));
        return c;
    }
    static final String[] ITEMS={"balloon","power","speed","needle"};
    static void sparkle(Canvas c,int x,int y,int n){c.set(x,y,WHITE);for(int i=1;i<=n;i++){c.set(x+i,y,WHITE);c.set(x-i,y,WHITE);c.set(x,y+i,WHITE);c.set(x,y-i,WHITE);}}
    /** k: Game.Item 순서(물풍선 수, 물줄기, 속도, 바늘). 색 테두리 배지 위에 아이콘을 올린다. */
    static Canvas item(int k,int f){
        Canvas c=new Canvas(42,45);int rim=new int[]{BLUE,PURPLE,RED,GOLD}[k],plate=rgb(244,250,255),glass=rgb(214,236,250);
        part(c,p->{p.fill(p.ell(21,25,17,17),rim);p.bevel(p.ell(21,25,14,14),plate,2);});
        if(k==0)part(c,p->{
            int knot=mix(BLUE,INK,.35);p.rect(18,14,6,2,knot);p.rect(19,16,4,2,knot);
            p.bevel(p.ell(21,27,9,9),BLUE,1);p.rect(16,22,3,2,mix(BLUE,WHITE,.8));p.set(15,25,mix(BLUE,WHITE,.8));
        });
        if(k==1)part(c,p->{
            boolean[] bulb=p.ell(21,29,9,8);
            p.rect(18,12,6,3,rgb(190,130,70));p.rect(19,15,4,7,glass);p.fill(bulb,glass);
            p.fill(p.below(bulb,27),PURPLE);p.fill(Canvas.and(bulb,p.rr(0,27,42,1,0)),mix(PURPLE,WHITE,.45));
            p.rect(15,25,2,2,WHITE);p.set(18+f*3,32-f,mix(PURPLE,WHITE,.7));p.set(24-f*2,30+f,mix(PURPLE,WHITE,.7));
        });
        if(k==2){
            for(int i=0;i<3;i++)c.rect(7+(f+i)%3*2,21+i*5,4,1,mix(RED,WHITE,.25));
            part(c,p->{
                p.rect(17,17,9,12,RED);p.fill(p.rr(17,25,16,9,3),RED);p.rect(18,18,1,9,mix(RED,WHITE,.5));
                p.rect(16,14,11,3,GOLD);p.rect(16,34,18,2,rgb(240,244,250));
                p.line(24,19,22,22,GOLD,1);p.rect(22,22,4,1,GOLD);p.line(25,23,23,26,GOLD,1);
            });
        }
        if(k==3){
            part(c,p->{p.line(13,34,27,20,METAL,2);p.line(13,34,27,20,rgb(236,242,250),1);p.set(12,36,METAL);});
            part(c,p->{p.fill(p.ell(30,18,4,4),RED);p.rect(28,16,2,2,mix(RED,WHITE,.7));});
        }
        int[] at={33,12,2, 34,13,1, 9,35,1};sparkle(c,at[f*3],at[f*3+1],at[f*3+2]);
        return c;
    }

    // ---- 타일 ----
    static Canvas ground(int v){
        Canvas c=new Canvas(40,40);int base=v==0?rgb(136,206,86):rgb(124,196,78),dark=mix(base,INK,.16),light=mix(base,WHITE,.28);
        c.rect(0,0,40,40,base);java.util.Random r=new java.util.Random(v+11);
        for(int i=0;i<7;i++){int x=r.nextInt(37),y=r.nextInt(37)+1;c.set(x,y,dark);c.set(x+1,y+1,dark);c.set(x+2,y,dark);}
        for(int i=0;i<6;i++){int x=r.nextInt(39),y=r.nextInt(39);c.set(x,y,light);c.set(x+1,y,light);}
        return c;
    }
    static Canvas crate(){
        Canvas c=new Canvas(40,44);int ink=rgb(98,58,26),wood=rgb(224,162,86),lid=rgb(246,204,128),frame=rgb(182,118,54);
        c.rect(0,0,40,44,ink);
        c.rect(1,1,38,9,lid);c.rect(1,1,38,1,mix(lid,WHITE,.45));c.rect(13,2,1,8,wood);c.rect(26,2,1,8,wood);
        c.rect(1,11,38,32,frame);c.rect(1,11,38,1,mix(frame,WHITE,.35));c.rect(1,41,38,2,mix(frame,ink,.4));
        c.rect(4,14,32,25,ink);c.rect(5,15,30,23,wood);c.rect(5,15,30,1,mix(wood,ink,.35));
        c.rect(15,16,1,22,frame);c.rect(25,16,1,22,frame);
        c.line(6,16,31,35,ink,4);c.line(7,17,30,34,frame,2);c.line(7,17,30,34,mix(frame,WHITE,.35),1);
        for(int[] n:new int[][]{{2,12},{36,12},{2,39},{36,39}})c.rect(n[0],n[1],2,2,lid);
        c.clear(0,0);c.clear(39,0);
        return c;
    }
    static Canvas wall(){
        Canvas c=new Canvas(40,44);int ink=rgb(30,44,78),cap=rgb(180,200,226),face=rgb(114,140,180),mortar=rgb(70,92,134);
        c.rect(0,0,40,44,ink);
        c.rect(1,1,38,9,cap);c.rect(1,1,38,1,mix(cap,WHITE,.5));c.rect(20,2,1,8,mix(cap,ink,.25));c.rect(1,9,38,1,mix(cap,ink,.2));
        c.rect(1,11,38,32,mortar);
        for(int row=0;row<3;row++)for(int x=row%2==0?1:-9;x<39;x+=20){
            int x0=Math.max(1,x),x1=Math.min(38,x+18),y=11+row*11;
            c.rect(x0,y,x1-x0+1,10,face);c.rect(x0,y,x1-x0+1,1,mix(face,WHITE,.35));c.rect(x0,y+9,x1-x0+1,1,mix(face,ink,.3));
        }
        c.clear(0,0);c.clear(39,0);
        return c;
    }

    // ---- 경기 UI 틀 ----
    static void plate(Graphics2D g,int x,int y,int w,int h,int fill){
        g.setColor(new Color(INK));g.fillRect(x,y,w,h);
        g.setColor(new Color(fill));g.fillRect(x+2,y+2,w-4,h-4);
        g.setColor(new Color(mix(fill,WHITE,.3)));g.fillRect(x+2,y+2,w-4,2);
        g.setColor(new Color(mix(fill,INK,.35)));g.fillRect(x+2,y+h-4,w-4,2);
    }
    /** 좌표는 Main.Panel의 arena/sidebar가 그리는 글자·캐릭터 위치에 맞춘다. */
    static BufferedImage matchFrame(){
        BufferedImage img=new BufferedImage(800,600,BufferedImage.TYPE_INT_ARGB);Graphics2D g=img.createGraphics();
        int back=rgb(16,60,116),deep=rgb(12,44,92),panel=rgb(22,78,150),slot=rgb(26,96,178),sky=rgb(150,214,244);
        g.setColor(new Color(back));g.fillRect(0,0,800,600);
        g.setColor(new Color(mix(back,WHITE,.07)));for(int y=0;y<600;y+=8)for(int x=y/8%2*4;x<800;x+=8)g.fillRect(x,y,2,2);
        plate(g,10,20,620,540,rgb(48,140,222));g.setColor(new Color(INK));g.fillRect(18,28,604,524);
        plate(g,10,564,620,28,deep);
        plate(g,640,10,156,26,deep);plate(g,640,42,156,398,panel);
        plate(g,650,50,136,28,deep);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font("Dialog",Font.BOLD,10));g.setColor(new Color(GLOW));g.drawString("TIME",659,68);
        for(int i=0;i<8;i++){
            int y=83+i*44;plate(g,650,y,136,42,slot);
            g.setColor(new Color(INK));g.fillRect(656,y+3,50,36);g.setColor(new Color(sky));g.fillRect(658,y+5,46,32);
            g.setColor(new Color(INK));g.fillRect(709,y+4,16,14);g.setColor(new Color(BLUE));g.fillRect(710,y+5,14,12);
            g.setColor(new Color(INK));g.fillRect(728,y+4,54,14);g.setColor(new Color(deep));g.fillRect(729,y+5,52,12);
        }
        plate(g,640,468,156,86,panel);
        g.setColor(new Color(INK));g.fillRect(666,474,52,58);g.setColor(new Color(sky));g.fillRect(668,476,48,54);
        g.dispose();return img;
    }

    static void write(File dir,String name,BufferedImage img)throws IOException{ImageIO.write(img,"png",new File(dir,name+".png"));}
    static Canvas strip(int w,int h,int n,java.util.function.IntFunction<Canvas> frame){Canvas s=new Canvas(w*n,h);for(int f=0;f<n;f++)s.blit(frame.apply(f),f*w,0);return s;}
    public static void generate(File dir)throws IOException{
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Cannot create "+dir);
        for(Bot b:new Bot[]{PACKET,SOCKET}){
            Canvas walk=new Canvas(b.w*6,b.h*4);
            for(int d=0;d<4;d++)for(int f=0;f<6;f++)walk.blit(bot(b,d,f,false),f*b.w,d*b.h);
            write(dir,b.name,walk.image());write(dir,b.name+"-out",strip(b.w,b.outH,11,f->out(b,f)).image());
        }
        write(dir,"balloon",strip(44,41,3,AssetGen::balloon).image());write(dir,"bubble",strip(72,72,9,AssetGen::bubble).image());
        for(int k=0;k<4;k++){int kind=k;write(dir,"item-"+ITEMS[k],strip(42,45,3,f->item(kind,f)).image());}
        write(dir,"ground",strip(40,40,2,AssetGen::ground).image());write(dir,"crate",crate().image());write(dir,"wall",wall().image());
        write(dir,"match-frame",matchFrame());
    }
}
