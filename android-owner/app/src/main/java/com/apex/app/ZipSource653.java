package com.apex.app;

import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;
import java.util.zip.*;

/** Strict non-executing ZIP metadata and selective decompression. No extraction paths. */
public final class ZipSource653 {
    public static final long SOURCE_MAX=50L*1024*1024, ENTRY_MAX=50L*1024*1024, TOTAL_MAX=200L*1024*1024;
    public static final int FILE_MAX=10*1024*1024, MAX_ENTRIES=400, CENTRAL_MAX=2*1024*1024;
    public interface Range { long size(); byte[] read(long off,int len) throws IOException; }
    public static final class Invalid extends IOException { public Invalid(String message){super(message);} }
    public static final class Entry {
        public final String name; public final long size,compressed,offset,crc; public final int method; public final boolean directory;
        Entry(String n,long size,long comp,long off,long crc,int method,boolean dir){name=n;this.size=size;compressed=comp;offset=off;this.crc=crc;this.method=method;directory=dir;}
    }
    private static int u16(byte[] a,int p){return (a[p]&255)|((a[p+1]&255)<<8);}
    private static long u32(byte[] a,int p){return ((long)u16(a,p))|(((long)u16(a,p+2))<<16);}
    private static void require(boolean b,String m)throws Invalid{if(!b)throw new Invalid(m);}
    private static byte[] exact(Range r,long p,int n)throws IOException{require(p>=0&&n>=0&&p+n<=r.size(),"bounds");byte[] a=r.read(p,n);require(a.length==n,"short");return a;}
    private static String name(byte[] b,boolean utf8)throws IOException{
        String n;
        try{n=(utf8?StandardCharsets.UTF_8:Charset.forName("CP437")).newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString();}
        catch(Exception ex){throw new Invalid("name");}
        require(!n.isEmpty()&&n.length()<=512&&!n.startsWith("/")&&!n.contains("\\")&&!n.contains(":")&&!n.chars().anyMatch(c->c<32||c==127),"path");
        String[] parts=n.split("/",-1);
        for(int i=0;i<parts.length;i++)require(!(parts[i].equals(".")||parts[i].equals("..")||parts[i].isEmpty()&&i!=parts.length-1),"path");
        return n;
    }
    public static List<Entry> inspect(Range r)throws IOException{
        long sz=r.size();require(sz>=22&&sz<=SOURCE_MAX,"size");
        int tailLen=(int)Math.min(sz,65557), end=-1;byte[] tail=exact(r,sz-tailLen,tailLen);
        for(int j=tailLen-22;j>=0;j--)if(u32(tail,j)==0x06054b50L&&j+22+u16(tail,j+20)==tailLen){end=j;break;}
        require(end>=0,"end");require(u16(tail,end+4)==0&&u16(tail,end+6)==0,"multidisk");
        int count=u16(tail,end+10);require(count==u16(tail,end+8)&&count>0&&count<=MAX_ENTRIES,"entries");
        long centralSize=u32(tail,end+12),centralOffset=u32(tail,end+16),endOffset=sz-tailLen+end;
        require(centralSize>=46&&centralSize<=CENTRAL_MAX&&centralOffset+centralSize==endOffset,"central");
        byte[] cd=exact(r,centralOffset,(int)centralSize);ArrayList<Entry> out=new ArrayList<>();HashSet<String> names=new HashSet<>();ArrayList<long[]> ranges=new ArrayList<>();int p=0;long total=0;
        for(int i=0;i<count;i++){
            require(p+46<=cd.length&&u32(cd,p)==0x02014b50L,"central");
            int maker=u16(cd,p+4)>>8,flags=u16(cd,p+8),method=u16(cd,p+10),nlen=u16(cd,p+28),extra=u16(cd,p+30),comment=u16(cd,p+32),disk=u16(cd,p+34);
            long crc=u32(cd,p+16),comp=u32(cd,p+20),unc=u32(cd,p+24),attr=u32(cd,p+38),local=u32(cd,p+42);
            require(disk==0&&(flags&~0x080E)==0&&(method==0||method==8)&&nlen>0&&nlen<=1024&&p+46+nlen+extra+comment<=cd.length,"unsupported");
            require(unc<=ENTRY_MAX&&comp<=SOURCE_MAX&&local<centralOffset&&!(unc>0&&comp==0),"size");
            require(unc<=1024*1024||unc<=comp*100L,"ratio");total+=unc;require(total<=TOTAL_MAX,"expanded");
            int mode=(int)(attr>>>16)&0170000;
            require(!(maker==3||maker==19)||mode==0||mode==0100000||mode==0040000,"link");
            require((attr&0x400)==0,"link");
            byte[] rawName=Arrays.copyOfRange(cd,p+46,p+46+nlen);String n=name(rawName,(flags&0x800)!=0);
            boolean directory=n.endsWith("/");require(!directory||unc==0&&comp==0||unc==0&&method==8&&comp<=32,"directory");
            require(mode!=0040000||directory,"directory");require(names.add(n.toLowerCase(Locale.ROOT)),"duplicate");
            byte[] l=exact(r,local,30);require(u32(l,0)==0x04034b50L&&u16(l,6)==flags&&u16(l,8)==method,"local");
            int ln=u16(l,26),le=u16(l,28);require(ln==nlen&&Arrays.equals(rawName,exact(r,local+30,ln)),"local");
            long data=local+30L+ln+le,finish=data+comp;
            require(data<=centralOffset&&finish<=centralOffset,"bounds");
            if((flags&8)==0)require(u32(l,14)==crc&&u32(l,18)==comp&&u32(l,22)==unc,"local");
            else{
                require((u32(l,14)==0||u32(l,14)==crc)&&(u32(l,18)==0||u32(l,18)==comp)&&(u32(l,22)==0||u32(l,22)==unc),"local");
                byte[] d=exact(r,finish,12);int q=0;if(u32(d,0)==0x08074b50L){d=exact(r,finish,16);q=4;}
                require(u32(d,q)==crc&&u32(d,q+4)==comp&&u32(d,q+8)==unc,"descriptor");finish+=12+q;require(finish<=centralOffset,"bounds");
            }
            if(method==0)require(comp==unc,"stored");
            ranges.add(new long[]{local,finish});out.add(new Entry(n,unc,comp,data,crc,method,directory));p+=46+nlen+extra+comment;
        }
        require(p==cd.length,"central");
        ranges.sort(Comparator.comparingLong(a->a[0]));long prev=0;
        for(long[] rr:ranges){require(rr[0]==prev,"overlap_or_gap");prev=rr[1];}
        require(prev==centralOffset,"local_gap");
        return Collections.unmodifiableList(out);
    }
    private static class Slice extends InputStream{
        final Range r;final long end;long pos;
        Slice(Range r,long p,long n){this.r=r;pos=p;end=p+n;}
        public int read()throws IOException{byte[] x=new byte[1];return read(x,0,1)<0?-1:x[0]&255;}
        public int read(byte[] b,int off,int n)throws IOException{if(n==0)return 0;if(pos>=end)return -1;int k=(int)Math.min(n,end-pos);byte[] x=exact(r,pos,k);System.arraycopy(x,0,b,off,k);Arrays.fill(x,(byte)0);pos+=k;return k;}
    }
    public static byte[] extract(Range r,Entry e)throws IOException{
        require(!e.directory&&e.size>0&&e.size<=FILE_MAX,"entry_size");
        ByteArrayOutputStream result=new ByteArrayOutputStream((int)e.size);CRC32 crc=new CRC32();byte[] buf=new byte[65536];Inflater inflater=e.method==8?new Inflater(true):null;
        Slice slice=new Slice(r,e.offset,e.compressed);
        try(InputStream in=inflater==null?slice:new InflaterInputStream(slice,inflater,65536)){
            int n;while((n=in.read(buf))!=-1){require(result.size()+n<=e.size&&result.size()+n<=FILE_MAX,"expanded");result.write(buf,0,n);crc.update(buf,0,n);}
            require(result.size()==e.size&&crc.getValue()==e.crc,"crc");
            if(inflater!=null)require(inflater.finished()&&inflater.getBytesRead()==e.compressed,"deflate");
            else require(slice.pos==e.offset+e.compressed,"stored");
            return result.toByteArray();
        }finally{Arrays.fill(buf,(byte)0);if(inflater!=null)inflater.end();}
    }
}

