package com.alios.launcher;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Reads the minSdkVersion attribute from an APK's compiled Android binary XML manifest. */
final class ApkManifestReader {
  private static final int RES_STRING_POOL_TYPE = 0x0001;
  private static final int RES_XML_START_ELEMENT_TYPE = 0x0102;
  private static final int MAX_MANIFEST_BYTES = 4 * 1024 * 1024;
  private ApkManifestReader() { }

  static int minSdkVersion(java.io.File apk) throws Exception {
    ZipFile zip = new ZipFile(apk);
    try {
      ZipEntry entry = zip.getEntry("AndroidManifest.xml");
      if (entry == null || entry.getSize() < 8 || entry.getSize() > MAX_MANIFEST_BYTES)
        throw new Exception("APK manifest is missing or too large.");
      InputStream input = zip.getInputStream(entry);
      byte[] xml;
      try { xml = readLimited(input, MAX_MANIFEST_BYTES); } finally { input.close(); }
      return parseMinSdk(xml);
    } finally { zip.close(); }
  }

  static int parseMinSdk(byte[] xml) throws Exception {
    if (xml == null || xml.length < 8 || u16(xml, 0) != 0x0003) throw new Exception("APK manifest is not Android binary XML.");
    ArrayList<String> strings = new ArrayList<String>();
    int minSdk = 1;
    int cursor = u16(xml, 2);
    while (cursor + 8 <= xml.length) {
      int type = u16(xml, cursor), headerSize = u16(xml, cursor + 2), chunkSize = (int)u32(xml, cursor + 4);
      if (chunkSize < headerSize || cursor + chunkSize > xml.length) throw new Exception("Malformed APK manifest chunk.");
      if (type == RES_STRING_POOL_TYPE) strings = readStringPool(xml, cursor, headerSize, chunkSize);
      else if (type == RES_XML_START_ELEMENT_TYPE && chunkSize >= 36 && strings.size() > 0) {
        String elementName = stringAt(strings, (int)u32(xml, cursor + 20));
        if ("uses-sdk".equals(elementName)) {
          int attributeStart = u16(xml, cursor + 24);
          int attributeSize = u16(xml, cursor + 26);
          int attributeCount = u16(xml, cursor + 28);
          int first = cursor + 16 + attributeStart;
          if (attributeSize < 20 || attributeCount > 256 || first < cursor || first + (long)attributeSize * attributeCount > cursor + chunkSize)
            throw new Exception("Malformed APK uses-sdk manifest element.");
          for (int i = 0; i < attributeCount; i++) {
            int at = first + i * attributeSize;
            String name = stringAt(strings, (int)u32(xml, at + 4));
            if (!"minSdkVersion".equals(name)) continue;
            int rawValue = (int)u32(xml, at + 8);
            int valueType = xml[at + 15] & 255;
            long data = u32(xml, at + 16);
            if (valueType == 0x10 || valueType == 0x11) minSdk = (int)data;
            else {
              String value = rawValue >= 0 ? stringAt(strings, rawValue) : stringAt(strings, (int)data);
              try { minSdk = Integer.parseInt(value); } catch (Exception e) { throw new Exception("APK minSdkVersion is not a numeric API level."); }
            }
            if (minSdk < 1 || minSdk > 10000) throw new Exception("APK minSdkVersion is outside the supported range.");
            return minSdk;
          }
        }
      }
      cursor += chunkSize;
    }
    return minSdk;
  }

  private static ArrayList<String> readStringPool(byte[] xml, int start, int headerSize, int chunkSize) throws Exception {
    if (chunkSize < 28 || headerSize < 28) throw new Exception("Malformed APK string pool.");
    int count = (int)u32(xml, start + 8), styleCount = (int)u32(xml, start + 12);
    int flags = (int)u32(xml, start + 16), stringsStart = (int)u32(xml, start + 20);
    if (count < 0 || count > 100000 || styleCount < 0 || styleCount > 100000) throw new Exception("APK manifest string pool is too large.");
    long offsetsAt = start + headerSize;
    long stringsAt = start + stringsStart;
    if (offsetsAt + (long)count * 4 > start + chunkSize || stringsAt > start + chunkSize) throw new Exception("Malformed APK string pool offsets.");
    boolean utf8 = (flags & 0x100) != 0;
    ArrayList<String> result = new ArrayList<String>(count);
    for (int i=0;i<count;i++) {
      long position = stringsAt + u32(xml, (int)offsetsAt + i * 4);
      if (position < start || position >= start + chunkSize) throw new Exception("Invalid APK string offset.");
      int p = (int)position;
      if (utf8) {
        int[] first = length8(xml, p); p = first[1];
        int[] second = length8(xml, p); p = second[1];
        int length = second[0]; if (length < 0 || p + length > start + chunkSize) throw new Exception("Invalid APK UTF-8 string.");
        result.add(new String(xml, p, length, Charset.forName("UTF-8")));
      } else {
        int[] length = length16(xml, p); p = length[1];
        int bytes = length[0] * 2; if (length[0] < 0 || p + bytes > start + chunkSize) throw new Exception("Invalid APK UTF-16 string.");
        result.add(new String(xml, p, bytes, Charset.forName("UTF-16LE")));
      }
    }
    return result;
  }

  private static int[] length8(byte[] b, int p) throws Exception {
    if (p >= b.length) throw new Exception("Truncated APK string pool.");
    int n = b[p++] & 255;
    if ((n & 0x80) != 0) { if (p >= b.length) throw new Exception("Truncated APK string length."); n = ((n & 0x7f) << 8) | (b[p++] & 255); }
    return new int[] { n, p };
  }
  private static int[] length16(byte[] b, int p) throws Exception {
    int n = u16(b, p); p += 2;
    if ((n & 0x8000) != 0) { n = ((n & 0x7fff) << 16) | (int)u16(b, p); p += 2; }
    return new int[] { n, p };
  }
  private static String stringAt(ArrayList<String> strings, int index) {
    return index >= 0 && index < strings.size() ? strings.get(index) : "";
  }
  private static int u16(byte[] b, int p) throws Exception {
    if (p < 0 || p + 2 > b.length) throw new Exception("Truncated APK binary manifest.");
    return (b[p] & 255) | ((b[p + 1] & 255) << 8);
  }
  private static long u32(byte[] b, int p) throws Exception {
    if (p < 0 || p + 4 > b.length) throw new Exception("Truncated APK binary manifest.");
    return (b[p] & 255L) | ((b[p + 1] & 255L) << 8) | ((b[p + 2] & 255L) << 16) | ((b[p + 3] & 255L) << 24);
  }
  private static byte[] readLimited(InputStream input, int max) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int n;
    while ((n = input.read(buffer)) != -1) { if (out.size() + n > max) throw new Exception("APK manifest exceeds the safe size limit."); out.write(buffer,0,n); }
    return out.toByteArray();
  }
}
