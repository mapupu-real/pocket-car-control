package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.InflaterInputStream;

import static org.junit.Assert.*;

public final class HongqiBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static final int TOTAL_680_W = 84, TOTAL_680_H = 36;
    private static final String TOTAL_680_ZRGBA = "eNrtmmdoFUEQxxNbEhV7wd4wigXsDSs2LJjYTdTYOxZU8IMNFbErogFFEWIX1AQUkSBiw6gR7BLsGrtiwRZLov+FER6b2b3duwu8hLfw+5LM7H933t2b2dkXFhYaoREaoZF71IxuVRm0BJ1BX9Af9Abd6W9tQAOyi/SgUxq0ADEgHkwE48Aw0osGxXzcVzHQlPY0HEwAY8Ag2ltNn3SqgTngNPgA/loSY6HVEGwGGYZz/wJnwTxQysXeKpHvFfDbQO8zSAEjQFFLrSiwCmS5iGEgsYbPRiLI8aDzCQy12N9U8nGrdwd0sIjlKY9xtInnbp+0BAMM9Bb5pPUddDXQW2sw1x/wFXyheXPcxBP/b6fREHO+ANdAGr2Xt8FHjc9TEK7Ra27wHojn9jl4TXvT2Qq7KI1eBfBT8XzPohxRlvELB8VBVdAYdKHcUcshnqsZrccgDpTR+NUFyxRrbaXxO6T43PZTnivD+FQHCfR5cjGdrtEbzdif8DOXSnoHJC2RF+pY+M9l1jtYYVuYebZFLIcYahUC2xm94xqfTYx9dB7WXymS1i1L/wbMekcpbGsztodd5On30hzPNPb7JNu3eVzPyvG8aulf2yKeLRnbSS7WfFTOSxb7y8jjeMpru+nD8xmvsO3I2A50seZc73wQxXOLpCfyS2UL/4lMjDpbxDPWxZq3eYjnPZHzNJTU1ScGa0tg9njR6Tub6olYJr98UdUFQRJPE3KoZksHO2mfEYZrK0I1JTfndZBENdUSqo82giNUl3JrWaDRyi/xVNXVgw3XVx4kg2wPeiK+0xx08nM8/z9jUw3XWAWspB6Hrc5D6lFEFPB4Cn6Is4xDjew2jjIvRb8tyOOpy0dl6XzZgnqTqh7KUo3eBk18HoFUsBfsALvAQXCOqakD+wrdgjieGZZai5k1H9P0prm+41ZRpxvk9/bgDOOfVoDiKc7I76Q5LitsB3CxtNSLoF5N4BzZXL8hP8aT5kgzOUPi7yOZ/bVzobeMmad8AYrnBcN4jmL219CF3hxmngpBEs9kOSe40JP7hOlBEs+2jF2CHz1GjW2SZJul6z8r8oT8/XnK4n1v72J/yw3f9/qMXZKlljjPPZPmeGV51zHTQi+O8d+nsO3P2O6x3F8pquflfFRE0bvMYuqrGItnZT2z5vManxhFTSf6zK0VebMQ3XGsUNyHzlBo1VPUkKm0joqafQnfKeA+439Xs79UhaboCQwRdwOiRgmwj6S9Tab+BOe7UKNXArxxOEO+pmdC1PqZDmcbcT6qptE753Dm+Uq9AKH1gM7pTmep+Rq9noZnrSzDM9tH7rta0hzj43lziYNWtMd78FzvHveuS5qJPmn9Mb3zF++owV2pk9YqQy2RJy553Fs29QqjDL8HF3rc3xPQx/K7vgZYY/H7l/99OvH5N3KRp3vQGT3Ton91A6xzc2cofpNEfdUbhr3Cb+Ak/bYpKszDgH85Oi+PoDuG2cQkyumdbO4pDHuibag3PZI0x5N+P9BE3Pf7qCfyTjOqOeJIbyzlqF503x8eFhqhERqhETD+AVrSiVE=";
    private static final int UNIT_KM_W = 39, UNIT_KM_H = 24;
    private static final String UNIT_KM_ZRGBA = "eNpjYBgFwxnIqZmwA7EMFDMPMrd5APF/KJYZdduo2wbSbUAxQSBWgWJpqBg3EGsAsTyUzw/E7kAcBTVPEM0MSSD2AuJoIA4CYi1K3Qbk6wPxC6jcGyA2R9NzDYhLgPg7khkg/BuI26Bu2oYmB8NngViVHLcB2dZA/B4q/hiINbHo+Yuk9yfUTcj2v0Vi/8Iif55Ut0HFvkLFrgOxLB49e4FYHYgZgZgJiA2hYQKTPwTE2lB5ENYC4qNI8nJEus0GiOOgfgTxTwCxMAE9BgTk7bDIOyHJGxHpNmS8A5Tmycw/JkjyOljkDZDkTchw2xYgZh1EbgPFaToQ/4Py12CrYwfIbbC8kI8ktgSUxgeL26DijUjis0F5bLC4DSo3EUlu0iBzG6g8WoQk30Fnt4HKSw4QxiHPCJPHpWYUjAJ8AADtZj1N";
    private static final int EV_580KM_W = 85, EV_580KM_H = 24;
    private static final String EV_580KM_ZRGBA = "eNrtmHtozWEYx3d3yjZmB8l2JnFwDAdn5JLLyGbL/vAPzVKyjJBIIisphFxHSvwhLZeS9octkbbkdopciuWSyKUtd7mEtvk+9Zx6ent/l9OOc8nvrU/b732e533f3/f3e5/3+Z2kJKc5zWlOS8zm8QZ6gDwmNQ7X5wF+OxjEp4FZYCM4BI6DI2ALmA+yLOZPBpPBelDH8YdBLSgj/TQxpaCLyYtDTevF+kzRxAbAc4u4T6DSYO7h4J5FfDuo+B80xXUKeCHsbeASOA+awBNh+w0GKfEZ4Jnicx80gyD4qth8Cajp+3D2Pq6HiPs6QRprxq4RPpWKrUzYLgO3RvNdwmdvAmraFmZcobivCgOfPsKnWrGtEzafSa5tZ59Gu5qiL4efOTGQ+3pyring616ghJ41j5ejjDGAn/siPhd8UdB0qLivJTZ8qhRbrbC5TOYJsk+LHU1xPYbzUGjvTVRiHvF5+FPJbX/ADtayySD/3aF7CkPTd+LZEgUg0yQuQ6z9DVhAOZPfTfpbDm6yvUNdSxia3rKrKf6fwmci9b8CIzQxHSL2F2spdfug5HHVfjcCZ1QrWKurA9E3AdywiH9Ie0cTG1FNue+7WHO+Sa1wBQzj3EJn7Vh+B0P2q2Ak2wkfuC7sngid+6c0scvBS4u4z2CfWmdGUNOpYDG/U13sn2tR0/ot7NM09mJhH2ehaX9lzxNefgdXcU4IjeUVcSXKu7iM1kLzgUlgIZ0rwmfbP9JUcpHOIoNxrM61gLAXaux+YQ90sy6oEmPNEf3bua+T8rpBbAqfCeR3LQqaXgDpCaDpbDFWqejfE9rbFvEN7Hdb6d8sxs0yiQ/luWaTvV/Dz5auzxnk/njStFqMVSz6d4saJNPGexZU+leLccsNYnPBN/ZpsDij1oi+evUbJFqa8t4kbVaAuaCI6+LBnBep/6PY47JuWSnmaAHzODafc/JMcFT4nDa5B5pjE5gORlNNCZaCB8Jng41aaqvoP0Zndgw0TbP7rU+/FymxvW38fhLih24d6DtjM/4pyLZZ8x8UtroYaJrK9Xqnyf085vpU9z3fFxwArw1iv4CzYJTB/On8jdpqEP8W7Nf8FmCmKdWTJ4V9ZyzyKX8T0XfTeN5/M3gOdxh5103acf7w8+/FyWHEZ3OdXcT7v59FznIZ1Qusq8vMx2lOc5rTutv+ApZ3Tcg=";
    private static final int FUEL_100KM_W = 83, FUEL_100KM_H = 24;
    private static final String FUEL_100KM_ZRGBA = "eNrtmE1IVFEUxydFHRFHhhFlUMdNWo2So0wMaCi4KUZo4Sos2rSwTQgxCOJsihBdiDi4KwhEwUWLFimCyEQQOIuwWuQid4IofRJG1GDT/8IZOFzu+6i50ZvxHfjBvHvOue/Of947597xeFxzzTXXnGmh9mgVaCbKHb7WanAV3AJdFrGnQC9IgBR4CBZAEsTF99adj7HLIEc0O1TDRnAPvGdrTZjEnwWvWKyKQ3BFZ76TtcR6zoNH4IfiuyQMcirBLov7CV6DNMiAr5IvrCvf4Vp+ZmsTei7b0DLOYjZAvUKrGRYzqyvf4Vp+off6PggCrw0t77CYsEktPKSYVV35VlpizA9OE000VkM1pZWu68AlMELz+aU5gvR7XwPDRmtU3Pu66Dfs2o6WSRbjNZk7QzHPdOWbaSl6JTgg3wcQk3LeUp/7LtWyLJgiDdcMavdL0PaHz6lOLbcK1HLLrpb43Mfq1R44p8g5lupZVtLro1SnZf92qWtJY99obAe0mPT+TXCGakgZ6KZnLu9/DjrILwiDF8wfKlEtL4Ib9AzlKD5gsSeNWPj7Ff5B5u8pUS0566LHGMxj1a+izN+p8EeYP3oCtHwKKopQy0kWU2syV74OpXXlK97xUfCLrh+rzugO1/I2ixkyiAmAI4p5oivfoPeMsbEl0VOKSEt+709gAgzQeTQGboI3LGZcV77JnuguG38genAxaElxKxb/S+R5B3y68i326vPMlyoiLSvoLLhjoME+mJPP2oXmW2gp9oOLzD/9P7X8yzO9j/a3F+g9bfhX+bS/9hr1f9LTaxbjmmuuuWbXfgNzI+y6";
    private static final int SOC_75PCT_W = 58, SOC_75PCT_H = 23;
    private static final String SOC_75PCT_ZRGBA = "eNrtmF9ojlEcx7fXhrIkYbVmWLyJZrIZovyfPxdL4W6kzcW7JXFBlEtKS1koF3OxNOTCzfzZzdxxoUQha5QL0pZpUVqK4Xv0ferb6T3ve86zPRf0nvpcPL/n9/c55/zOed+iosIojH97VKXr54KVASyy7Kt8bR3xy8ERcAV0gfOgCaQc+ntABuwNrPMY+B3APcu+x9c2S+xl4ItDvxcUW/orwDjfZxKu8+4k1hnZ/gS3wEXwQmzWWfr9lL8CUxJYt5cldsaR6+fQdQvZE9p2i2yWxDog8iaR70xg/84Aw/T/DpQ66hyO4fspbTsteVTPIT6XgkHK+hLqU6cl7sEcay9OndF83hZZhT2fsrfM+l6eQI1mDY0yxutse0LqHAGLhQWgLI//61KTmdsH4JPI1oLZksPVhObynMTc59DJ14cGwHHHN6oGHxx23dS5xOevppckUOM88I0xntk9Pka/vemwnw52gaPgBGgFNXy3FPyg/UnKWsBD8B4MgefgApgTs85OyXF3Dr1ya70a0qCB5/+I+EkH5nBf+t80q1fYvAQlgf7ng++0fzzBddEsuTQG2DWK3X7KBvj8xuwjsB3cEL2GwNy6xHbzBOvcFnrumb3M+TE2j0Q+RNkZkS0U/zsC8loie6J/Evb5Yclji6dNhvq/dI7kHD8lsso49wfevyK7NXl0U6ADtLGXrGbvMH10FeWjknOlR/yZcrb0WO+i3tzH88bcH9ol362eNdYwn7/3aA/9koB78TXPHDqoP2b6hPXuTg7/Y77nDn8jRN++1nMffZRvk41Bnp8pD3/V0v/OOnp7L+9FGuNtrjPB8lEM1oMNoC5wD07l/acObASbQH3cM80jXpm5//H3QUXhX4TC+J/GH7ZG+Vg=";
    private static final int DASHES_W = 40, DASHES_H = 12;
    private static final String DASHES_ZRGBA = "eNpjYBgFIwXIqZkwAbECmZiJ2uZgcZ8IEP8nE4tQ25xR94049w3q/DEKhh8AAA890eE=";
    private static final int TIME_717_W = 205, TIME_717_H = 27;
    private static final String TIME_717_ZRGBA = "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";
    private static final int TIME_JUST_NOW_W = 118, TIME_JUST_NOW_H = 27;
    private static final String TIME_JUST_NOW_ZRGBA = "eNrtWmtIFUEU9uatzAdZ9riGjyAzkqAi7UFE+iOSyh5SRBRBVlQYEmX1O6o/1Y+bhIUF0S+hsIKCxCCiMCIjUjCsIAwkelrgLdR8dCa+lcO0c+/u3XHvDXbg4+7OOXt2Zr6ZM2fO3oQEr3jFK17xSryUnPzCsYRUTfAr3pFJuATkeqPuCq+HCMOasEfxjkTCD+hUmsjFnEhnyCUUEXYQrhHKJf0kQpZDpFoYm1WEXotoNHl+Gvrd5YZdN3il68OEAQZDZ0iqTyE8tDNf6H6jhrZWW+C1lOmrxr0f8o94Jo9QTMggBCALuWHXph+eyNqwzKofNuFVBRWvfYRX8N2zY8xrpwUdY/yDuF9ngVetdm36aT8biwU2nxX+opBQwOp8hPnCluAUdQavZzGPBNe+MHYj+eFW2Gt06IdHxp8wi5DDZBlYQ1uc8KrTrkn7Aw7nfqdZzER18yD/TchG3QbUfSMkS7ye0hQzPIe92w7t8PFvhn/JgewZ9pRKh7xqszsKvA6r5j/V34f8HO6f4P4k0/kfeDXWzxnCYlzfdeqHddqNwGuWVT/M1uM/vIr2YB4OMR0ePw3ivoLxel7hMzPjgFcR078ndBMaUL9aA6/a7Ebg9QXhqQRD1ibVt1rgdUDB54AJryp8ZXvzTAtow3NNkXTtxE30e5S1qQPtcRw36bLrBq8m73gJvf0mMqu8Jmk8kxnw2+BVnK1DqDuoKx7WZdemH57AZAVW/bBNXh9DFoTfLWN28w0/HAe8ij3pA+rWauRVi90IvP7E3OFQyX6F8cNBSXeQncN5/QxCC2TH8exSM7tx4Ie3snY1auRVi13FOTOkQB/bF0NhkOKA1zeQ7QvHayzjJuZXhjAPxe9cTbxqsavog4i3q4F8Vn8PNuqiGBfjjJ0ewQ/3QFYWr7wil2KcQUpwfVFDPKzNrqIPYl9rh77wr1WIVY2c7qIoxqUJz5cwXsW8uU6ohc5MvpfGMa9XcF3K4gWxL22Txn8vOCqyyKs2u2H6IXJ4N0xii5oo16rIM33CGW1kvbL4V+QSd+L6O2FMnPLaRbhJqDfym8hRizxlDR9/RdwScsOuog/jsa6C7FvCMFu/wh8fI6zBGvNHsGfkwWrleJj5AZGHuIPrevZsXO6vVvLzNnnValfSqUJur1fi8gvhAuG14nwwBJ125DQfibw9s9vCfHAA5+2/sRFhEuZON9a0qF8RDa84I+RJMNp8azR4pftx7Fux4W+62PexALAcsh437Eq26qRcUDPWVBrTWUI4Af/QHeYseJW1bzdhF2GOpLMZOsWQi7oGqU12eE0L057Lo8TrepN3PYAs30TW4YZdydYmwmn8TrbY3+n4/iZ88nbCAcIRwkrFeupn+ao0aX6+I0yJlleWs5T7/Jmw0CGvufjfQYVUL8/VtyKeMenvMP7XUO6G3Rj812aq8C2qONykLh3xvECiBfvZkh+OuP877I+P+ctkRX8D+PXF2q5XvOIVr3jFnfIHHpVFRQ==";
    private static final int TIME_1MIN_AGO_W = 157, TIME_1MIN_AGO_H = 27;
    private static final String TIME_1MIN_AGO_ZRGBA = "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";
    private static final int OPAQUE_680_W = 50, OPAQUE_680_H = 23;
    private static final String OPAQUE_680_ZRGBA = "eNrtV/lTjVEY/jdsg6yjjUqlFF1UGmVCRmEkWw1JkQgxRRQaa5LshIo2kbSnREmSSqkkqUT2fXv0nvGd6d77fd8tM/JLP7xz75z3ec573nPe7XvxEXjRK73Sg1Lb/AYZBaW4dDUHMckZSLpegLS8EuTdqcS96qeinNZ3P5CSWYiQvVHw8d+G5T4BWLUuCEE7w3E+MR0NbR9kbbZ9+IX0/FLsOnAcqzcEM77P+q3YtjsC8am5ePb6a5fPn5CaBxt7Z/QdpIM+A7VFxWLSdDVezu0HMDK3keSQDNcxxamYFFG7ReX1mGgzQ5avbWCB2MtZGn04c/Gq7Pml/Hj+/icMx03heh0DS8xwXoJ5i7zgNN8dppZ2XDdgiD7KapqU+M1vvsHYwlYJM8HaEQ5OrrC2n4Oho4yVdLfu18r6YWhmzbCDRhji0PEY3K1qROPLT8zO4+fv8bDxJduDYqszr6TqCbfj7uXP/FLdm/YTMKpvQjEj6BznLEZN0ys1PzcEhnGM3+ZQSR8q6ls5LjD0YLdyqfBeDedKvTvlm4A5fCpOSRcWfpLrpO6acofiijCz53tIn6XsEd8rOj6tW37cqWzg3Kgz8RoxJ84nK+kojwVd06svknYoxghjP8u1S3cafuwCixVBqD49evZakkvvTjlBXP2xVizPKAfoDeiXap6NgwvT9xusy3z6Gz+o/nTHDykZoTsOi1f4Md9U+VmF92E7fa4sf7zCgdVfVW5P+yHISD0zPKhrVeLTGxqYTpblDeuou34BIWp94F/5oRpX+SUPcSEpHdNmLhCtBYlp+Up3HnEiFtdyi5FXXMF66em4Kyw3Bczm7ft6xA/q32KYpvbPGDhsDMMsW+nP1wOC97I16j2VDW2iXKrF5gp7hrNznPdf/WA95k+/ozwR1tZt2cnjRq6uubh5Mtwku9lK68Fhh7ltudlFMdWJYag/StbOisd8L+pZUjV8cEePJIyH90a+7h+4m63119LDk44FTfdJ9bPz+r7Is9w21TYxLtVLrZFGDEP3IWWD7NM5CEfvr1obKaaE+CGh2U/Q7Y86x9fpzeNSstm8VF7XwvLrStZtePpu4Rg3D1+12axzTdyx5whSc4pQcLcamYVliDx9EZZTHDkmdP9R2XdfsNRbrc7S7DfaRMF9ZD2g4z+dU+DVt77TOCMKQjMPnVvV9kL3NV3im1hMZTOSnB91LW/hsnCF7D7U784lXFfj1jxth++mHdA3VojXXG0TuLqvxs3SalHbLW+/s/nEzGqaKF/PaCLWbgpRm73khHpD9KVrbF+qJfQ9EXEyjn1/0DeGJj7ZovNm3yrHjZIqth/lVlft033TnER8iq3qxvbeb8Je6XH5Dd1VPw0=";

    private static int[] decodeRgba(String zb64, int w, int h) throws Exception {
        byte[] compressed = Base64.getDecoder().decode(zb64);
        byte[] raw;
        try (InflaterInputStream in = new InflaterInputStream(new ByteArrayInputStream(compressed))) {
            raw = in.readAllBytes();
        }
        int[] argb = new int[w * h];
        for (int i = 0; i < argb.length; i++) {
            int r = raw[i * 4] & 0xff;
            int g = raw[i * 4 + 1] & 0xff;
            int b = raw[i * 4 + 2] & 0xff;
            int a = raw[i * 4 + 3] & 0xff;
            argb[i] = (a << 24) | (r << 16) | (g << 8) | b;
        }
        return argb;
    }

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static String sha256Hex(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    @Test public void verifiesSignedHongqiPackMetadataUnifiedSlotsVoiceAndTenActions() throws Exception {
        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("hongqi-v1.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);
        BrandConfig config = new BrandConfig(pack);
        assertTrue(WidgetIcons.allowsRenderedFallback(config));
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("HONGQI", pack.id());
        assertEquals("红旗", pack.name());
        assertEquals(1, pack.version());
        assertTrue(pack.minPhoneVersionCode() >= 197 && pack.minPhoneVersionCode() <= BuildConfig.VERSION_CODE);
        assertEquals("6.1.01", pack.officialVersionName());
        assertEquals("com.sunao.qm.qm_android", pack.packageName());
        assertEquals("com.qiming.hqzl.control.appwidget.VehStateAppWidget4x2Provider", pack.provider());
        assertEquals(2026120213L, pack.officialVersion());
        assertEquals("92d90f16d159a838317f42347efbab5cc361b6f2701c42a9227ffd2b0f1d8eae", pack.certificate());
        assertEquals("control_app_widget_veh_state_4x2", pack.layout());
        assertTrue(pack.matchesLayout("control_app_widget_veh_state_4x2"));
        assertTrue(pack.matchesLayout("control_app_widget_veh_state_4x4"));
        assertFalse(pack.matchesLayout("control_app_widget_veh_state_2x2"));

        assertEquals(List.of("iv_car_4_2", "iv_car"), pack.vehicleImages());
        assertEquals("iv_visitor", pack.login());
        assertEquals("tv_value", pack.total());
        assertEquals("tv_km", pack.totalUnit());
        assertEquals(List.of("tv_percent_e", "tv_percent_e_single"), pack.electrics());
        assertEquals(List.of("progress_percent_e", "progress_percent_e_single"), pack.electricBars());
        assertEquals(List.of("tv_percent", "tv_percent_single"), pack.fuels());
        assertEquals(List.of("progress_percent", "progress_percent_single"), pack.fuelBars());
        assertEquals("tv_charge", pack.charge());
        assertEquals("tv_warning", pack.motion());
        assertEquals(List.of("tv_time"), pack.times());

        assertNotNull(pack.controls());
        assertTrue(pack.controls().isIconButtons());
        assertFalse(pack.controls().foregroundLaunch());
        assertEquals("rl_content", pack.controls().vehicleContainer());
        assertEquals(List.of("ib_refresh", "flipper", "ll_logo", "tv_time"), pack.controls().refreshViews());
        assertEquals(11, pack.controls().slots().size());
        assertEquals(10, pack.controls().actionLabels().size());

        assertTrue(BrandConfig.knownVoiceNamespace(BrandConfig.HONGQI_NAMESPACE));
        assertTrue(MiHomeVoice.supported(BrandConfig.HONGQI_NAMESPACE));
        assertEquals(16, MiHomeVoice.commands(BrandConfig.HONGQI_NAMESPACE).length);
        assertEquals(CarAction.LOCK, MiHomeVoice.action(BrandConfig.HONGQI_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertEquals(CarAction.LOCK, MiHomeVoice.action(BrandConfig.HONGQI_NAMESPACE, MiHomeVoice.Command.UNLOCK));
        assertEquals(CarAction.CHARGE_PORT,
                MiHomeVoice.action(BrandConfig.HONGQI_NAMESPACE, MiHomeVoice.Command.CHARGE_PORT_OPEN));
        assertEquals(CarAction.LI_REMOTE,
                MiHomeVoice.action(BrandConfig.HONGQI_NAMESPACE, MiHomeVoice.Command.LI_REMOTE));

        byte[] iconBytes = Files.readAllBytes(brandPacksDir().resolve("assets/hongqi/v1/icon.webp"));
        assertEquals("hongqi/v1/icon.webp", pack.icon().path());
        assertEquals(sha256Hex(iconBytes), pack.icon().sha256());
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(iconBytes);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] previewBytes = Files.readAllBytes(brandPacksDir().resolve("assets/hongqi/v1/preview.webp"));
        assertTrue(previewBytes.length > 0 && previewBytes.length <= 128 * 1024);
    }

    @Test public void readsQimiaoCustomFontBitmapsAndMemoizesRelativeTimeDigests() throws Exception {
        assertEquals("680", BitmapTextReader.readTelemetryText(
                decodeRgba(TOTAL_680_ZRGBA, TOTAL_680_W, TOTAL_680_H), TOTAL_680_W, TOTAL_680_H));
        assertEquals("km", BitmapTextReader.readTelemetryText(
                decodeRgba(UNIT_KM_ZRGBA, UNIT_KM_W, UNIT_KM_H), UNIT_KM_W, UNIT_KM_H));
        assertEquals("580km", BitmapTextReader.readTelemetryText(
                decodeRgba(EV_580KM_ZRGBA, EV_580KM_W, EV_580KM_H), EV_580KM_W, EV_580KM_H));
        assertEquals("100km", BitmapTextReader.readTelemetryText(
                decodeRgba(FUEL_100KM_ZRGBA, FUEL_100KM_W, FUEL_100KM_H), FUEL_100KM_W, FUEL_100KM_H));
        assertEquals("75%", BitmapTextReader.readTelemetryText(
                decodeRgba(SOC_75PCT_ZRGBA, SOC_75PCT_W, SOC_75PCT_H), SOC_75PCT_W, SOC_75PCT_H));
        assertEquals("--", BitmapTextReader.readTelemetryText(
                decodeRgba(DASHES_ZRGBA, DASHES_W, DASHES_H), DASHES_W, DASHES_H));
        assertEquals("7/17 08:56", BitmapTextReader.readTelemetryText(
                decodeRgba(TIME_717_ZRGBA, TIME_717_W, TIME_717_H), TIME_717_W, TIME_717_H));
        assertEquals("680", BitmapTextReader.readTelemetryText(
                decodeRgba(OPAQUE_680_ZRGBA, OPAQUE_680_W, OPAQUE_680_H), OPAQUE_680_W, OPAQUE_680_H));

        BitmapTextReader.Inspection justNow = BitmapTextReader.inspect(
                decodeRgba(TIME_JUST_NOW_ZRGBA, TIME_JUST_NOW_W, TIME_JUST_NOW_H),
                TIME_JUST_NOW_W, TIME_JUST_NOW_H);
        BitmapTextReader.Inspection oneMinAgo = BitmapTextReader.inspect(
                decodeRgba(TIME_1MIN_AGO_ZRGBA, TIME_1MIN_AGO_W, TIME_1MIN_AGO_H),
                TIME_1MIN_AGO_W, TIME_1MIN_AGO_H);
        assertEquals("", justNow.text());
        assertTrue(justNow.inkDigest() != 0L);
        assertEquals("", oneMinAgo.text());
        assertTrue(oneMinAgo.inkDigest() != 0L);
        assertNotEquals(justNow.inkDigest(), oneMinAgo.inkDigest());

        BrandPack pack = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("hongqi-v1.brandpack")));
        WidgetTree tree = new WidgetTree(new BrandConfig(pack));
        long t0 = LocalDateTime.of(2026, 12, 21, 9, 15, 0).atZone(ZONE).toInstant().toEpochMilli();
        long t1 = LocalDateTime.of(2026, 12, 21, 9, 18, 0).atZone(ZONE).toInstant().toEpochMilli();
        assertEquals("09:15", tree.resolveBitmapField(justNow, true, t0, ZONE));
        assertEquals("09:15", tree.resolveBitmapField(justNow, true, t1, ZONE));
        assertEquals("", tree.resolveBitmapField(justNow, false, t1, ZONE));
        assertEquals("09:18", tree.resolveBitmapField(oneMinAgo, true, t1, ZONE));
    }

    @Test public void readsDualEnergyProgressBarsAndRejectsSkeletonZeroBars() throws Exception {
        BrandPack pack = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("hongqi-v1.brandpack")));
        long now = LocalDateTime.of(2026, 7, 17, 9, 0, 0).atZone(ZONE).toInstant().toEpochMilli();

        Map<String, String> phevTexts = new HashMap<>();
        phevTexts.put("tv_value", BitmapTextReader.readTelemetryText(
                decodeRgba(TOTAL_680_ZRGBA, TOTAL_680_W, TOTAL_680_H), TOTAL_680_W, TOTAL_680_H));
        phevTexts.put("tv_km", BitmapTextReader.readTelemetryText(
                decodeRgba(UNIT_KM_ZRGBA, UNIT_KM_W, UNIT_KM_H), UNIT_KM_W, UNIT_KM_H));
        phevTexts.put("tv_percent_e", BitmapTextReader.readTelemetryText(
                decodeRgba(EV_580KM_ZRGBA, EV_580KM_W, EV_580KM_H), EV_580KM_W, EV_580KM_H));
        phevTexts.put("tv_percent", BitmapTextReader.readTelemetryText(
                decodeRgba(FUEL_100KM_ZRGBA, FUEL_100KM_W, FUEL_100KM_H), FUEL_100KM_W, FUEL_100KM_H));
        phevTexts.put("tv_time", BitmapTextReader.readTelemetryText(
                decodeRgba(TIME_717_ZRGBA, TIME_717_W, TIME_717_H), TIME_717_W, TIME_717_H));
        Map<String, Integer> phevBars = Map.of("progress_percent_e", 85, "progress_percent", 22);

        VehicleStatus phev = pack.read(k -> phevTexts.getOrDefault(k, ""), Set.of("rl_content")::contains,
                names -> names.stream().filter(phevBars::containsKey).map(phevBars::get).findFirst().orElse(null),
                now, ZONE, true);
        assertEquals(Integer.valueOf(680), phev.totalKm());
        assertEquals(Integer.valueOf(580), phev.electricKm());
        assertEquals(Integer.valueOf(100), phev.fuelKm());
        assertEquals(Integer.valueOf(85), phev.electricPercent());
        assertEquals(Integer.valueOf(22), phev.fuelPercent());
        assertTrue(phev.updatedAt() > 0);

        assertEquals(VehicleStatus.EMPTY, pack.read(k -> phevTexts.getOrDefault(k, ""),
                Set.of("rl_content", "iv_visitor")::contains,
                names -> 85, now, ZONE, true));

        Map<String, String> skeletonTexts = Map.of("tv_value", "--", "tv_km", "km", "tv_time", "7/17 08:56");
        Map<String, Integer> zeroBars = Map.of("progress_percent_e", 0, "progress_percent", 0);
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> skeletonTexts.getOrDefault(k, ""),
                Set.of("rl_content")::contains,
                names -> names.stream().filter(zeroBars::containsKey).map(zeroBars::get).findFirst().orElse(null),
                now, ZONE, true));
    }
}
