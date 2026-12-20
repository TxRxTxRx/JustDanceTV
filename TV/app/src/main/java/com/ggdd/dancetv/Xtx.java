package com.ggdd.dancetv;

import android.graphics.Bitmap;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** BC1/BC3 mip zero, shared by full art and action thumbnails. */
final class Xtx {
    private static int u8(byte[] b,int p) { return b[p]&255; }
    private static int rgb565(int v) { int r=(v>>11)&31,g=(v>>5)&63,b=v&31; return ((r*255/31)<<16)|((g*255/63)<<8)|(b*255/31); }
    private static int mix(int a,int b,int wa,int wb,int div) {
        int r=(((a>>16)&255)*wa+((b>>16)&255)*wb)/div;
        int g=(((a>>8)&255)*wa+((b>>8)&255)*wb)/div;
        int bl=((a&255)*wa+(b&255)*wb)/div; return (r<<16)|(g<<8)|bl;
    }
    static Bitmap decode(byte[] bytes) throws IOException {
        return decode(bytes, false);
    }

    static Bitmap decode(byte[] bytes, boolean thumbnail) throws IOException {
        return pixels(bytes, thumbnail).bitmap();
    }

    static final class Pixels {
        final int width, height;
        final int[] argb;

        Pixels(int width, int height) {
            this.width = width;
            this.height = height;
            argb = new int[width * height];
        }

        Bitmap bitmap() {
            return Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888);
        }
    }

    static final class Surface {
        final int width, height, blockBytes, blockHeight, begin, size;

        Surface(int width, int height, int bytes, int bh, long offset, long length, boolean atlas)
                throws IOException {
            int limit = atlas ? 4096 : 2048;
            if (width <= 0 || width > limit || height <= 0 || height > limit
                    || offset < 0 || offset > Integer.MAX_VALUE || length < 0 || length > Integer.MAX_VALUE)
                throw new IOException("Invalid texture dimensions or range");
            this.width = width;
            this.height = height;
            blockBytes = bytes;
            blockHeight = bh;
            begin = (int) offset;
            size = (int) length;
        }

        // XTX stores groups of 64 x 8 bytes in block-linear order. DDS uses consecutive rows.
        int offset(int x, int y) {
            int stride = ((width + 3) / 4) * blockBytes;
            int xb = x * blockBytes, bh = blockHeight;
            if (bh == 0) return y * stride + xb;
            int gobs = (stride + 63) / 64;
            return (y / (8 * bh)) * 512 * bh * gobs + (xb / 64) * 512 * bh
                    + ((y % (8 * bh)) / 8) * 512 + ((xb % 64) / 32) * 256
                    + ((y % 8) / 2) * 64 + ((xb % 32) / 16) * 32 + (y % 2) * 16 + xb % 16;
        }
    }

    static Surface header(byte[] bytes, long length, boolean atlas) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (!atlas && bytes.length >= 4 && b.getInt(0) == 0x20534444) return Dds.parse(b, 0);
        if (!atlas && bytes.length >= 48 && b.getInt(44) == 0x20534444) return Dds.parse(b, 44);
        if (bytes.length < 244 || b.getInt(44) != 0x4e764644 || b.getInt(60) != 0x4e764248
                || b.getInt(216) != 0x4e764248 || b.getInt(240) != 3)
            throw new IOException("Invalid XTX header");
        int fmt = b.getInt(124), log = b.getInt(204) & 7;
        if ((fmt != 0x44 && fmt != 0x42) || log > 4) throw new IOException("Unsupported XTX texture");
        long offset = b.getLong(232), size = b.getLong(224);
        if (offset < 28 || offset > length - 216 || size > length - 216 - offset)
            throw new IOException("Invalid XTX data range");
        int height = b.getInt(112), bh = 1 << log;
        // Short mip chains can declare a larger block height than level zero occupies.
        while (bh > 1 && height <= bh * 16) bh >>= 1;
        return new Surface(b.getInt(108), height, fmt == 0x44 ? 16 : 8,
                bh, 216 + offset, size, atlas);
    }

    static Pixels pixels(byte[] bytes, boolean thumbnail) throws IOException {
        Surface surface = header(bytes, bytes.length, false);
        return decodeBlocks(surface, bytes, thumbnail);
    }

    // One representative pixel per 4x4 block keeps transparent edges without a full ARGB allocation.
    static Pixels decodeBlocks(Surface surface, byte[] bytes, boolean thumbnail) throws IOException {
        int w = surface.width, height = surface.height;
        int wb = (w + 3) / 4, hb = (height + 3) / 4;
        int fmt = surface.blockBytes == 16 ? 0x44 : 0x42;
        Pixels result = new Pixels(thumbnail ? wb : w, thumbnail ? hb : height);
        int[] pixels = result.argb, colors = new int[4], alphas = new int[8];
        ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int y = 0; y < hb; y++) for (int x = 0; x < wb; x++) {
                int off = surface.offset(x, y);
                if (off + surface.blockBytes > surface.size) throw new IOException("Invalid texture block offset");
                int p = surface.begin + off;
                long ai=0;int colorOffset=p;
                if(fmt==0x44) { int a0=u8(bytes,p),a1=u8(bytes,p+1);alphas[0]=a0;alphas[1]=a1;
                    if(a0>a1) for(int i=1;i<=6;i++) alphas[i+1]=((7-i)*a0+i*a1)/7;
                    else {for(int i=1;i<=4;i++)alphas[i+1]=((5-i)*a0+i*a1)/5;alphas[6]=0;alphas[7]=255;}
                    for(int i=0;i<6;i++)ai|=(long)u8(bytes,p+2+i)<<(8*i);colorOffset+=8;
                }
                int c0=u8(bytes,colorOffset)|(u8(bytes,colorOffset+1)<<8),c1=u8(bytes,colorOffset+2)|(u8(bytes,colorOffset+3)<<8);
                colors[0]=rgb565(c0);colors[1]=rgb565(c1);boolean transparent=fmt==0x42 && c0<=c1;
                colors[2]=transparent?mix(colors[0],colors[1],1,1,2):mix(colors[0],colors[1],2,1,3);colors[3]=transparent?0:mix(colors[0],colors[1],1,2,3);
                long ci=((long)b.getInt(colorOffset+4))&0xffffffffL;
                int bestA=-1,bestC=0;
                for(int py=0;py<4;py++)for(int px=0;px<4;px++){int i=py*4+px,xx=x*4+px,yy=y*4+py;int index=(int)((ci>>(2*i))&3);int alpha=fmt==0x44?alphas[(int)((ai>>(3*i))&7)]:(transparent&&index==3?0:255);
                    int col=(alpha<<24)|colors[index];
                    if(thumbnail){ if(alpha>bestA){bestA=alpha;bestC=col;} }
                    else if(xx<w&&yy<height) pixels[yy*w+xx]=col;
                }
                if(thumbnail) pixels[y*wb+x]=bestC;
            }
        return result;
    }
}
