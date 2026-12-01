# RootHelper.main is started by name from a root shell (app_process), not from app code.
-keep class com.example.prockill.RootHelper { public static void main(java.lang.String[]); }
