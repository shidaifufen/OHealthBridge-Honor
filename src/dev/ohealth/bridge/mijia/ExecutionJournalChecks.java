package dev.ohealth.bridge.mijia;
import android.content.*;import android.os.Bundle;import java.util.concurrent.Callable;import java.util.concurrent.atomic.AtomicInteger;
final class ExecutionJournalChecks {
 static int run(Context ctx)throws Exception{
  SharedPreferences p=ctx.getSharedPreferences("watch_voice_journal_checks",0);p.edit().clear().commit();int n=0;AtomicInteger submitted=new AtomicInteger();
  Callable<Bundle> fake=()->{submitted.incrementAndGet();Bundle b=new Bundle();b.putBoolean("ok",true);b.putString("replyText","模拟结果");return b;};
  try{
   if(!ExecutionJournal.execute(p,"first","测试甲",fake).getBoolean("ok"))throw new AssertionError("initial result");n++;
   if(!ExecutionJournal.execute(p,"first","测试甲",fake).getBoolean("ok")||submitted.get()!=1)throw new AssertionError("duplicate");n++;
   if(ExecutionJournal.execute(p,"first","测试乙",fake).getBoolean("ok")||submitted.get()!=1)throw new AssertionError("ID substitution");n++;
   Callable<Bundle> uncertain=()->{submitted.incrementAndGet();throw new java.io.IOException("simulated lost result");};
   if(ExecutionJournal.execute(p,"lost","测试丙",uncertain).getBoolean("ok")||submitted.get()!=2)throw new AssertionError("uncertain");n++;
   if(ExecutionJournal.execute(p,"lost","测试丙",fake).getBoolean("ok")||submitted.get()!=2)throw new AssertionError("uncertain replay");n++;
   if(!ExecutionJournal.execute(p,"second","测试丁",fake).getBoolean("ok")||submitted.get()!=3)throw new AssertionError("new request");n++;
   return n;
  }finally{p.edit().clear().commit();}
 }
}
