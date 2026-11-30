package com.faishal.jarvis
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import org.json.JSONArray

class JarvisAccessibilityService: AccessibilityService() {
 companion object { var instance: JarvisAccessibilityService?=null }
 override fun onServiceConnected(){ super.onServiceConnected(); instance=this }
 override fun onDestroy(){ instance=null; super.onDestroy() }
 override fun onAccessibilityEvent(event:AccessibilityEvent?) {}
 override fun onInterrupt() {}

 fun executeJson(raw:String, done:(String)->Unit){
  try {
   val arr=JSONObject(raw).getJSONArray("actions")
   Thread {
    var msg="Command complete."
    for(i in 0 until arr.length()){
      val a=arr.getJSONObject(i)
      when(a.getString("type")){
       "open_app" -> openApp(a.getString("package"))
       "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
       "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
       "type_text" -> typeText(a.getString("text"))
       "tap_text" -> tapText(a.getString("text"))
       "scroll" -> scroll(a.getString("direction"))
      }
      Thread.sleep(500)
    }
    done(msg)
   }.start()
  } catch(e:Exception){ done("Action failed: ${e.message}") }
 }

 private fun openApp(pkg:String){
  val i=packageManager.getLaunchIntentForPackage(pkg) ?: throw Exception("App not installed")
  i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i)
 }
 private fun findText(n:AccessibilityNodeInfo?, text:String):AccessibilityNodeInfo?{
  if(n==null)return null
  if(n.text?.toString()?.contains(text,true)==true || n.contentDescription?.toString()?.contains(text,true)==true)return n
  for(i in 0 until n.childCount){val r=findText(n.getChild(i),text);if(r!=null)return r}
  return null
 }
 private fun tapText(text:String){
  val root=rootInActiveWindow ?: throw Exception("No active window")
  val n=findText(root,text) ?: throw Exception("Text not found: $text")
  var p=n
  while(p!=null){if(p.isClickable){p.performAction(AccessibilityNodeInfo.ACTION_CLICK);return};p=p.parent}
  throw Exception("Element not clickable")
 }
 private fun typeText(text:String){
  val root=rootInActiveWindow ?: throw Exception("No active window")
  var n=root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
  if(n==null) n=root
  val b=Bundle();b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text)
  if(!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,b))throw Exception("No editable field focused")
 }
 private fun scroll(direction:String){
  val root=rootInActiveWindow ?: return
  val n=findScrollable(root) ?: return
  n.performAction(if(direction=="up") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
 }
 private fun findScrollable(n:AccessibilityNodeInfo?):AccessibilityNodeInfo?{
  if(n==null)return null
  if(n.isScrollable)return n
  for(i in 0 until n.childCount){val r=findScrollable(n.getChild(i));if(r!=null)return r}
  return null
 }
}
