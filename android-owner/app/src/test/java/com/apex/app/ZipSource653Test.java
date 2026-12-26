package com.apex.app;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;
public class ZipSource653Test{
    static ZipSource653.Range range(byte[] b){return new ZipSource653.Range(){public long size(){return b.length;}public byte[] read(long o,int n){return Arrays.copyOfRange(b,(int)o,(int)o+n);}};}
    static byte[] zip(String name,byte[] payload,int method)throws Exception{
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        try(ZipOutputStream out=new ZipOutputStream(b)){ZipEntry e=new ZipEntry(name);e.setTime(0);e.setMethod(method);
            if(method==ZipEntry.STORED){CRC32 c=new CRC32();c.update(payload);e.setSize(payload.length);e.setCompressedSize(payload.length);e.setCrc(c.getValue());}
            out.putNextEntry(e);out.write(payload);out.closeEntry();
        }return b.toByteArray();
    }
    static void reject(byte[] a)throws Exception{try{ZipSource653.inspect(range(a));fail("accepted invalid ZIP");}catch(ZipSource653.Invalid expected){}}
    static int central(byte[] a){for(int i=0;i<a.length-4;i++)if(a[i]==0x50&&a[i+1]==0x4b&&a[i+2]==1&&a[i+3]==2)return i;throw new AssertionError();}
    @Test public void storedAndDeflatedSelectiveExtraction()throws Exception{
        byte[] data="Merhaba dünya".getBytes("UTF-8");
        for(int method:new int[]{ZipEntry.STORED,ZipEntry.DEFLATED}){byte[] b=zip("source/hello.txt",data,method);var r=range(b);var rows=ZipSource653.inspect(r);assertEquals(1,rows.size());assertArrayEquals(data,ZipSource653.extract(r,rows.get(0)));}
    }
    @Test public void rejectsTraversalLinkBombAndLocalMismatch()throws Exception{
        reject(zip("../evil.txt",new byte[]{1},0));reject(zip("/root/evil.txt",new byte[]{1},0));reject(zip("C:/evil.txt",new byte[]{1},0));
        byte[] link=zip("link.txt",new byte[]{1},0);int c=central(link);link[c+5]=3;link[c+40]=0;link[c+41]=(byte)0xA0;reject(link);
        reject(zip("bomb.txt",new byte[2*1024*1024],8));
        byte[] mismatch=zip("safe.txt",new byte[]{1},0);mismatch[30]='X';reject(mismatch);
        byte[] crc=zip("safe.txt",new byte[]{1,2,3},0);int nameLen=(crc[26]&255)|((crc[27]&255)<<8),extra=(crc[28]&255)|((crc[29]&255)<<8);crc[30+nameLen+extra]^=1;
        var rows=ZipSource653.inspect(range(crc));try{ZipSource653.extract(range(crc),rows.get(0));fail("bad crc accepted");}catch(ZipSource653.Invalid expected){}
    }
    @Test public void exact50MiBSourceAndAboveBound()throws Exception{
        int overhead=zip("padding.bin",new byte[0],0).length;
        byte[] b=zip("padding.bin",new byte[(int)ZipSource653.SOURCE_MAX-overhead],0);
        assertEquals(ZipSource653.SOURCE_MAX,b.length);assertEquals(1,ZipSource653.inspect(range(b)).size());
        reject(Arrays.copyOf(b,b.length+1));
    }
}

