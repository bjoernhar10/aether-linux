# termux.c registriert keine Methoden dynamisch: JNI-Symbole heißen
# Java_com_termux_terminal_JNI_*, Klasse und native Methoden müssen ihren Namen behalten.
-keep class com.termux.terminal.JNI { native <methods>; }
