# The native engine reaches these through JNI by name; R8 must not rename or drop them.
-keep,includedescriptorclasses class com.valhalla.valhalla.http.ValhallaHttpClient {
    com.valhalla.valhalla.http.ValhallaHttpResponse get(java.lang.String, long, long, boolean);
    com.valhalla.valhalla.http.ValhallaHttpResponse head(java.lang.String, int);
}
-keep,includedescriptorclasses class com.valhalla.valhalla.http.ValhallaHttpResponse {
    boolean success;
    int httpCode;
    long lastModified;
    byte[] body;
}
-keep class com.valhalla.valhalla.ValhallaKotlin { *; }
