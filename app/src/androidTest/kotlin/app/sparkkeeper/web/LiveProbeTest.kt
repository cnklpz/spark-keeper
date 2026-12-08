package app.sparkkeeper.web

import android.util.Log
import android.webkit.WebSettings
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.sparkkeeper.data.Db
import app.sparkkeeper.engine.ApiSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 对真实抖音账号的手动探针，平时跳过。用 am instrument 带参数运行：
 *   -e live 1                      只读资料 + 建会话，不发消息
 *   -e live 1 -e send <好友名>      再给这个好友真实发一条
 * 日志 tag SkProbe，不打印 cookie、ticket。
 */
/** 列出页面里会话对象的字段：名字、类型、短值；ticket / token 类只给长度 */
private const val GROUP_DUMP_JS = """(function(){
var seen={},out=[];
function names(o){var n={},p=o;for(var i=0;p&&p!==Object.prototype&&i<4;i++,p=Object.getPrototypeOf(p)){Object.getOwnPropertyNames(p).forEach(function(k){if(k!=='constructor')n[k]=1;});}return Object.keys(n);}
function desc(o,depth){var r={};if(!o||typeof o!=='object')return r;names(o).slice(0,150).forEach(function(k){var v;try{v=o[k];}catch(e){r[k]='err';return;}var t=typeof v;
 if(t==='function')return;
 if(/ticket|token|secret/i.test(k)){r[k]=t+':len'+(v==null?0:String(v).length);}
 else if(t==='string'||t==='number'||t==='boolean'||t==='bigint'){r[k]=t+':'+String(v).slice(0,40);}
 else if(v&&t==='object'&&depth<1&&!Array.isArray(v)&&!(v instanceof Map)){r[k]=desc(v,depth+1);}
 else r[k]=Array.isArray(v)?'array'+v.length:(v instanceof Map?'map'+v.size:String(v===null?'null':t));});return r;}
document.querySelectorAll('*').forEach(function(el){Object.keys(el).forEach(function(key){if(key.indexOf('__reactFiber$')!==0)return;
 var f=el[key];for(var d=0;f&&d<30;d++,f=f.return){var c=f.memoizedProps&&f.memoizedProps.conversation;
  if(c&&(c.id||c.conversationId)){var id=String(c.id||c.conversationId);if(seen[id])break;seen[id]=1;
   if(c.type===2||id.indexOf(':')<0){if(out.length<1)out.push(desc(c,0));}break;}}});});
return JSON.stringify({groups:out,total:Object.keys(seen).length});})()"""

@RunWith(AndroidJUnit4::class)
class LiveProbeTest {
  private val args = InstrumentationRegistry.getArguments()

  private fun log(msg: String) {
    Log.i("SkProbe", msg)
    // 也写进测试状态，am instrument -r 的输出里能看到
    InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("stream", "SkProbe: $msg\n") })
  }

  @Test
  fun probe() {
    assumeTrue(args.getString("live") == "1")
    val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    val db = Db(ctx)
    val account = db.accounts().first()
    val friends = db.friends(account.id)
    log("账号 ${account.name}，好友 ${friends.size} 个，其中群 ${friends.count { it.isGroup }} 个")
    val scenario = ActivityScenario.launch(ComponentActivity::class.java)
    lateinit var activity: ComponentActivity
    scenario.onActivity { activity = it }
    try {
      runBlocking(Dispatchers.Main) {
        withTimeout(120_000) {
          val session = WebSession.create(activity, account.id, ChatConfig.REAL)
          try {
            val transport = WebTransport.open(session)
            log("隐藏网页通道：${if (transport != null) "已打开" else "打不开"}")
            val ua = WebSession.desktopUserAgent(WebSession.chromeMajor(WebSettings.getDefaultUserAgent(ctx)))
            val sendTo = args.getString("send")
            if (args.getString("groups") == "1") {
              session.load(ChatConfig.REAL.chatUrl)
              val probe = ChatDriver(session).gotoChat(60_000)
              log("私信页：${probe.state}")
              kotlinx.coroutines.delay(3_000)
              log(session.evaluateRaw(GROUP_DUMP_JS))
              return@withTimeout
            }
            if (sendTo == null) {
              val api = ImApi(transport!!, ua)
              val self = api.fetchSelf()
              log("读自己资料：${if (self is ImApi.SelfResult.Ok) "OK uid=${self.self.uid} 昵称=${self.self.nickname}" else self.toString()}")
              val selfUid = (self as ImApi.SelfResult.Ok).self.uid
              for (f in friends.filter { it.enabled && !it.isGroup }) {
                val peer = ImApi.peerUid(f.extId, selfUid)
                if (peer == null) {
                  log("${f.name}：没有对方 uid（extId=${f.extId}）")
                  continue
                }
                try {
                  val c = api.createConversation(selfUid, peer)
                  log("${f.name}：建会话 OK，id=${c.id}，shortId=${c.shortId}，ticket=${if (c.ticket.isNotEmpty()) "有" else "无"}")
                } catch (e: Exception) {
                  log("${f.name}：建会话失败 ${e.javaClass.simpleName}: ${e.message}")
                }
              }
            } else {
              val friend = friends.first { it.name == sendTo }
              log("${friend.name}：群=${friend.isGroup}，shortId=${if (friend.groupShortId != null) "有" else "无"}，ticket=${if (friend.groupTicket != null) "有" else "无"}")
              val template = args.getString("template")
              val text = if (template != null) {
                val hk = app.sparkkeeper.core.Hitokoto.fetch()
                log("一言接口：${hk ?: "没取到，用内置句子"}")
                app.sparkkeeper.core.Templates.render(template, app.sparkkeeper.core.TemplateContext(friend.name, friend.streakDays, hitokoto = hk))
              } else {
                args.getString("text") ?: "续火花~"
              }
              log("文案：$text")
              val sender = ApiSender.create(ctx, account.id, transport)!!
              log("prepare：${sender.prepare(friends.map { it.extId })}")
              log("发给 ${friend.name}：${sender.send(friend, text)}")
            }
          } finally {
            session.destroy()
          }
        }
      }
    } finally {
      scenario.close()
    }
  }
}
