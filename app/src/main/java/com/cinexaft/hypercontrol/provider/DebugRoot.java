package com.cinexaft.hypercontrol.provider;
public final class DebugRoot{
public static final String METHOD="set_debug_switch",ENABLED="enabled",USB="usb";
private static final String U="adb_enabled";
private DebugRoot(){}
static String command(boolean enb,long es){
var g="[ \"$(/system/bin/id -u)\" = 0 ] || exit 20; "+"read -r up rest < /proc/uptime && [ \"${up%%.*}\" -lt "+es+" ] || exit 31; ";
return g+"exec "+put(U,enb);}
private static String put(String key,boolean enb){return"/system/bin/settings put global "+key+(enb?" 1":" 0");}}
