# MediaPipe gọi ngược từ mã native vào các lớp này.
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn com.google.auto.value.**
-dontwarn javax.lang.model.**
-dontwarn com.google.ai.edge.litertlm.**
# Flogger dò tên lớp trên ngăn xếp; đổi tên hay gộp hàm là MediaPipe sập khi khởi tạo.
-keep class com.google.common.flogger.** { *; }
-dontwarn com.google.common.flogger.**
