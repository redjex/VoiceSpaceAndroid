package com.voicespace.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.ContextThemeWrapper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.tabs.TabLayout;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** Fifty runtime contracts. Fresh UI/callback spy per case; only disposable storage owners. */
final class RedesignChecks {
    interface Case { void run() throws Exception; }
    static final class Result {
        int failed;
        String summary;
    }
    private final Instrumentation test;
    private final StringBuilder log = new StringBuilder();
    private int count, failed;
    private Activity host;
    private RecordingsView ui;
    private Spy spy;
    private RecordingStore store;
    private RecordingStore.Entry stored;
    private String owner;

    private RedesignChecks(Instrumentation test) { this.test = test; }
    static Result run(Instrumentation test) throws Exception { return new RedesignChecks(test).run(); }

    private Result run() throws Exception {
        host = test.startActivitySync(new Intent().setClassName(test.getTargetContext(),
                "com.voicespace.app.WorkspacePreviewActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        test.waitForIdleSync();
        storageCase("01 Unicode title and transcript survive disk reload", () -> {
            RecordingStore.Entry e = reload();
            require(e.title.equals(stored.title) && e.segments.get(0).text.equals(stored.segments.get(0).text), "Unicode changed");
        });
        storageCase("02 Segment timestamps and speaker identity survive reload", () -> {
            RecordingStore.Segment s = reload().segments.get(0);
            require(s.startMs == 1000 && s.endMs == 6500 && s.speaker.equals("1"), "segment metadata changed");
        });
        storageCase("03 Duration creation date status and speaker estimate persist", () -> {
            RecordingStore.Entry e = reload();
            require(e.durationMs == 23000 && e.createdAt == 1700000000000L && e.status.equals("completed") && e.speakerCount == 2, "record metadata changed");
        });
        storageCase("04 Updating metadata replaces rather than duplicates a recording", () -> {
            stored.title = "Обновлённая запись"; store.save(stored);
            List<RecordingStore.Entry> entries = new RecordingStore(test.getTargetContext(), owner).list();
            require(entries.size() == 1 && entries.get(0).title.equals(stored.title), "update duplicated or lost");
        });
        storageCase("05 Library reload sorts newest recording first", () -> {
            RecordingStore.Entry newer = store.create("Новая", ".wav"); newer.createdAt = stored.createdAt + 1;
            touch(new File(newer.audioPath)); store.save(newer);
            require(store.list().get(0).id.equals(newer.id), "wrong date order");
        });
        storageCase("06 Missing audio does not leave a playable phantom row", () -> {
            require(new File(stored.audioPath).delete(), "fixture deletion failed");
            require(store.list().isEmpty(), "missing audio listed");
        });
        storageCase("07 Damaged metadata does not hide valid recordings", () -> {
            write(new File(new File(stored.audioPath).getParentFile(), UUID.randomUUID() + ".json"), "{broken");
            require(store.list().size() == 1 && reload().id.equals(stored.id), "valid entry hidden");
        });
        storageCase("08 Invalid metadata ID cannot write outside recording directory", () -> {
            stored.id = "../escape";
            boolean rejected = false;
            try { store.save(stored); } catch (IllegalArgumentException expected) { rejected = true; }
            require(rejected && store.list().size() == 1, "invalid id accepted");
        });
        storageCase("09 Interrupted processing recovers saved audio without losing transcript", () -> {
            stored.status = "processing"; store.save(stored); store.recoverInterrupted();
            require(reload().status.equals("saved") && reload().segments.size() == 3, "recovery lost content");
        });
        storageCase("10 Interrupted zero-duration processing becomes failed", () -> {
            stored.status = "processing"; stored.durationMs = 0; store.save(stored); store.recoverInterrupted();
            require(reload().status.equals("failed"), "empty processing incorrectly recovered");
        });

        uiCase("11 Empty library renders helpful heading and explanatory copy", 1, () -> {
            List<TextView> copy = texts(ui);
            int substantial = 0;
            for (TextView t : copy) if (t.isShown() && !(t instanceof Button) && t.getText().length() > 35) substantial++;
            require(substantial >= 1 && find("Мои записи") != null, "empty library needs heading and helpful body");
        });
        uiCase("12 Empty surface renders predominantly light neutral pixels", 1, () -> {
            Bitmap image = draw(); int light = 0, total = 0;
            for (int y = image.getHeight()/5; y < image.getHeight()*4/5; y += 12)
                for (int x = 12; x < image.getWidth()-12; x += 12) {
                    int c = image.getPixel(x,y); total++;
                    if (Color.red(c)>235 && Color.green(c)>235 && Color.blue(c)>235 && Math.abs(Color.red(c)-Color.blue(c))<12) light++;
                }
            image.recycle(); require(light > total*.8, "surface is not light neutral");
        });
        uiCase("13 All dock actions have native button roles and keyboard focus", 1, () -> {
            for (String label : dock()) {
                View v = need(label); require(v instanceof Button && v.isFocusable(), label + " role/focus");
                require("android.widget.Button".contentEquals(v.createAccessibilityNodeInfo().getClassName()), label + " accessibility role");
            }
        });
        uiCase("14 All three dock controls have visible text labels", 1, () -> {
            for (String label : dock()) {
                View button = need(label); ViewGroup slot = (ViewGroup)button.getParent();
                boolean labelled = button instanceof TextView && ((TextView)button).getText().length()>0;
                for (TextView text : texts(slot)) if (text.isShown() && text.getText().length()>0) labelled = true;
                require(labelled, label + " has no visible label");
            }
        });
        uiCase("15 Dock touch targets are at least 48dp and fully visible", 1, () -> dockBounds());
        uiCase("16 Record tap invokes exactly one recording callback", 1, () -> {
            need("Начать запись").performClick(); require(spy.record == 1 && spy.total() == 1, "record misrouted");
        });
        uiCase("17 Import tap invokes only import callback", 1, () -> {
            need("Импортировать аудио").performClick(); require(spy.imported == 1 && spy.total() == 1, "import misrouted");
        });
        uiCase("18 Busy disables record and import and rejects touch events", 1, () -> {
            ui.setBusy(true);
            for (String label : new String[]{"Начать запись", "Импортировать аудио"}) {
                View v=need(label); require(!v.isEnabled(), label+" enabled"); tap(v);
            }
            require(spy.total()==0, "disabled touch dispatched action");
        });
        uiCase("19 Clearing busy restores record and import interaction", 1, () -> {
            ui.setBusy(true); ui.setBusy(false);
            require(need("Начать запись").isEnabled() && need("Импортировать аудио").isEnabled(), "controls did not recover");
            need("Импортировать аудио").performClick(); require(spy.imported==1, "restored import inert");
        });
        uiCase("20 Recording transition shows elapsed time and stop action", 1, () -> {
            ui.render(null,true,65000,.5f);
            require(need("01:05").isShown() && need("Идёт запись").isShown() && need("Остановить запись").isEnabled(), "recording state missing");
            need("Остановить запись").performClick(); require(spy.record==1, "stop not routed");
        });
        uiCase("21 Recording disables import and toolbar actions", 1, () -> {
            ui.render(null,true,0,0); require(!need("Импортировать аудио").isEnabled(), "import enabled");
            MaterialToolbar bar = type(ui,MaterialToolbar.class);
            for(int i=0;i<bar.getMenu().size();i++) require(!bar.getMenu().getItem(i).isEnabled(), "toolbar enabled during recording");
        });
        uiCase("22 Capture ticks preserve control identity and keyboard focus", 1, () -> {
            ui.render(null,true,0,0); View stop=need("Остановить запись"); stop.setFocusableInTouchMode(true); stop.requestFocus();
            ui.render(null,true,1000,.8f);
            require(need("Остановить запись")==stop && stop.hasFocus() && find("00:01")!=null, "tick rebuilt focused control");
        });
        uiCase("23 Stopping recording restores import and hides recording panel", 1, () -> {
            ui.render(null,true,1000,.5f); ui.render(null,false,0,0);
            require(need("Начать запись").isEnabled() && need("Импортировать аудио").isEnabled() && !need("Идёт запись").isShown(), "stop did not reset UI");
        });
        uiCase("24 Invalid elapsed time and amplitude render safely", 1, () -> {
            ui.render(null,true,-500,Float.NaN); layout(); require(find("00:00")!=null,"negative elapsed not clamped"); draw().recycle();
            ui.render(null,true,3600000,Float.POSITIVE_INFINITY); layout(); require(find("60:00")!=null,"hour duration truncated"); draw().recycle();
        });
        uiCase("25 Installed models hide setup and removal restores it", 1, () -> {
            ui.setModelsReady(true); require(!need("Аудио → текст").isShown(),"setup still visible");
            ui.setModelsReady(false); require(need("Аудио → текст").isShown(),"setup not restored");
        });
        uiCase("26 Download progress is live-announced and setup routes correctly", 1, () -> {
            ui.setModelStatus("  Загружено 42%  "); View progress=need("Загружено 42%");
            require(progress.getAccessibilityLiveRegion()==View.ACCESSIBILITY_LIVE_REGION_POLITE,"progress not announced");
            need("Загрузить").performClick(); require(spy.models==1 && spy.total()==1,"setup misrouted");
        });
        uiCase("27 Null rows are ignored and library count matches actual rows", 1, () -> {
            ui.render(Arrays.asList(null,fixture()),false,0,0); require(find("Все записи · 1")!=null,"null row counted");
            require(rows().size()==1,"wrong playable row count");
        });
        uiCase("28 Library row opens its exact recording ID", 1, () -> {
            RecordingStore.Entry e=fixture(); ui.render(Collections.singletonList(e),false,0,0);
            rows().get(0).performClick(); require(e.id.equals(spy.id) && spy.open==1 && spy.total()==1,"row routed wrong id");
        });
        uiCase("29 Mutated entry title and duration invalidate rendered library", 1, () -> {
            RecordingStore.Entry e=fixture(); ui.render(Collections.singletonList(e),false,0,0);
            e.title="Изменено"; e.durationMs=125000; ui.render(Collections.singletonList(e),false,0,0);
            require(find("Изменено")!=null && find("Проверка интерфейса · тест")==null && contains("02:05 ·"),"stale library content");
        });
        uiCase("30 Blank title and missing date display honest fallbacks", 1, () -> {
            RecordingStore.Entry e=fixture(); e.title="  "; e.createdAt=0;
            ui.render(Collections.singletonList(e),false,0,0);
            require(find("Без названия")!=null && contains("Дата не указана"),"fallback absent");
        });
        uiCase("31 Distinct speakers derive from nonblank transcript content", 1, () -> {
            RecordingStore.Entry e=fixture(); e.speakerCount=0;
            e.segments.add(segment(20000,22000,"3","  "));
            ui.render(Collections.singletonList(e),false,0,0);
            require(find("Расшифровка готова · Спикеров: ≈2")!=null,"speaker count includes blank speech or duplicates");
        });
        uiCase("32 Transcript defaults to chronological ordering without mutating source", 1, () -> {
            RecordingStore.Entry e=fixture(); Collections.reverse(e.segments); ui.showTranscript(e);
            require(bodyOrder().equals(Arrays.asList("Первый фрагмент.","Второй фрагмент.","Третий фрагмент.")),"transcript not chronological");
            require(e.segments.get(0).startMs==15000,"source segments mutated");
        });
        uiCase("33 Speaker tab groups speakers while retaining chronological segments", 1, () -> {
            ui.showTranscript(fixture()); type(ui,TabLayout.class).getTabAt(1).select();
            require(bodyOrder().equals(Arrays.asList("Первый фрагмент.","Третий фрагмент.","Второй фрагмент.")),"speaker grouping wrong");
        });
        uiCase("34 Switching back to time restores chronology", 1, () -> {
            ui.showTranscript(fixture()); type(ui,TabLayout.class).getTabAt(1).select();
            type(ui,TabLayout.class).getTabAt(0).select();
            require(bodyOrder().equals(Arrays.asList("Первый фрагмент.","Второй фрагмент.","Третий фрагмент.")),"time tab did not restore order");
        });
        uiCase("35 Transcript blocks align on a common editorial left edge", 1, () -> {
            ui.showTranscript(fixture()); layout();
            int[] a=new int[2],b=new int[2]; need("Первый фрагмент.").getLocationOnScreen(a); need("Второй фрагмент.").getLocationOnScreen(b);
            require(a[0]==b[0],"speaker blocks alternate left edges: "+a[0]+" / "+b[0]);
        });
        uiCase("36 Transcript body remains selectable and preserves full text", 1, () -> {
            ui.showTranscript(fixture());
            for(String text:bodyOrder()) require(((TextView)need(text)).isTextSelectable(),"body is not selectable");
            require(bodyOrder().size()==3,"body lost");
        });
        uiCase("37 Timestamp seek sends recording ID and exact millisecond offset", 1, () -> {
            RecordingStore.Entry e=fixture(); ui.showTranscript(e); need("00:08–00:12").performClick();
            require(spy.play==1 && e.id.equals(spy.id) && spy.position==8000,"seek offset/id wrong");
        });
        uiCase("38 Invalid segment interval clamps display and playback seek", 1, () -> {
            RecordingStore.Entry e=fixture(); e.segments.clear(); e.segments.add(segment(-1000,-2000,"","Слова")); ui.showTranscript(e);
            require(find("Спикер не определён")!=null,"unknown speaker invented"); need("00:00–00:00").performClick();
            require(spy.position==0 && spy.play==1,"negative seek escaped");
        });
        uiCase("39 Playback state updates stop label and survives tab rebuild", 1, () -> {
            ui.showTranscript(fixture()); need("Слушать запись").performClick(); require(spy.play==1 && spy.position==0,"full playback seek wrong");
            ui.setPlayback(true); type(ui,TabLayout.class).getTabAt(1).select(); require(find("Остановить воспроизведение")!=null,"play state lost");
            ui.setPlayback(false); require(find("Слушать запись")!=null,"playback stop not reflected");
        });
        uiCase("40 Back returns to existing library then reports unhandled", 1, () -> {
            RecordingStore.Entry e=fixture(); ui.render(Collections.singletonList(e),false,0,0); ui.showTranscript(e);
            require(ui.navigateBack() && find(e.title)!=null && rows().size()==1 && spy.leave==1,"back lost library or playback cleanup callback");
            require(!ui.navigateBack(),"home back should be unhandled");
        });
        uiCase("41 Library dock exits transcript without external callback", 1, () -> {
            ui.showTranscript(fixture()); need("Список записей").performClick(); require(find("Мои записи")!=null && spy.total()==0,"library navigation misrouted");
        });
        uiCase("42 Record from transcript returns home before callback", 1, () -> {
            ui.showTranscript(fixture()); need("Начать запись").performClick(); require(find("Мои записи")!=null && spy.record==1,"record leaves transcript active");
        });
        uiCase("43 Missing transcript offers models without fabricated text", 1, () -> {
            RecordingStore.Entry e=fixture(); e.segments.clear(); e.speakerCount=0; e.status="awaiting_models"; ui.showTranscript(e);
            require(find("Текст пока недоступен")!=null && bodyOrder().isEmpty() && type(ui,TabLayout.class)==null,"fabricated transcript");
            need("Настроить модели").performClick(); require(spy.models==1,"configure misrouted");
        });
        uiCase("44 Busy transcript disables recognition and speaker retry", 1, () -> {
            ui.setBusy(true); RecordingStore.Entry e=fixture(); e.status="speaker_error"; ui.showTranscript(e);
            require(!need("Повторить распознавание").isEnabled(),"speaker retry enabled");
            e.segments.clear(); ui.showTranscript(e); require(!need("Распознать").isEnabled(),"recognition enabled");
        });
        uiCase("45 Recognition retry routes correct ID while retaining partial text", 1, () -> {
            RecordingStore.Entry e=fixture(); e.status="speaker_error"; ui.showTranscript(e);
            require(find("Не удалось разделить спикеров")!=null && bodyOrder().size()==3,"partial transcript discarded");
            need("Повторить распознавание").performClick(); require(spy.transcribe==1 && e.id.equals(spy.id),"retry id wrong");
        });
        uiCase("46 No-speech result is explicit and recognition stays available", 1, () -> {
            RecordingStore.Entry e=fixture(); e.status="no_speech"; e.segments.clear(); ui.setModelsReady(true); ui.showTranscript(e);
            require(find("Речь не обнаружена")!=null && find("Настроить модели")==null,"no-speech state wrong");
            need("Распознать").performClick(); require(spy.transcribe==1 && e.id.equals(spy.id),"recognize misrouted");
        });
        uiCase("47 At 200 percent font empty copy fits without clipping", 2, () -> {
            require(ui.getResources().getConfiguration().fontScale==2f,"font configuration wrong"); textFits(ui); screenshot("redesign-empty-font200");
        });
        uiCase("48 At 200 percent font dock remains visible and nonoverlapping", 2, () -> { dockBounds(); screenshot("redesign-dock-font200"); });
        uiCase("49 At 200 percent font transcript wraps and tabs remain reachable", 2, () -> {
            ui.showTranscript(fixture()); layout(); textFits(ui);
            TabLayout tabs=type(ui,TabLayout.class); require(tabs.getTabMode()==TabLayout.MODE_SCROLLABLE,"large-font tabs not scrollable");
            tabs.getTabAt(1).select(); layout(); require(bodyOrder().size()==3,"large-font tab lost content"); dockBounds(); screenshot("redesign-transcript-font200");
        });
        uiCase("50 At 200 percent font long titles and model progress wrap", 2, () -> {
            RecordingStore.Entry e=fixture(); e.title="Длинное название встречи команды о планировании следующего выпуска приложения и доступности интерфейса";
            ui.setModelStatus("Загрузка моделей: 125 мегабайт из 400. Можно продолжать создавать записи.");
            ui.render(Collections.singletonList(e),false,0,0); layout(); textFits(ui);
            require(((TextView)need(e.title)).getLineCount()>1,"long title not wrapped"); screenshot("redesign-library-font200");
        });
        require(count==50,"suite must contain exactly 50 named checks, got "+count);
        captureStates();
        Result result=new Result(); result.failed=failed;
        result.summary="\nREDESIGN RESULT: "+(count-failed)+"/"+count+" PASS; "+failed+" FAIL\n"+log;
        test.runOnMainSync(() -> host.finish());
        return result;
    }

    private void check(String name, Case body) {
        count++;
        String line;
        try { body.run(); line="PASS "+name; }
        catch(Throwable e) { failed++; line="FAIL "+name+" :: "+e; }
        log.append(line).append('\n');
        Bundle update=new Bundle(); update.putString("stream",line+"\n"); test.sendStatus(0,update);
    }
    private void uiCase(String name,float scale,Case body) {
        check(name, () -> {
            final Throwable[] failure={null};
            test.runOnMainSync(() -> {
                try {
                    Configuration config=new Configuration(host.getResources().getConfiguration()); config.fontScale=scale;
                    Context context=new ContextThemeWrapper(host.createConfigurationContext(config),R.style.Theme_VoiceSpace_Workspace);
                    spy=new Spy(); ui=new RecordingsView(context,"Тест",spy); attach(); layout(); body.run();
                } catch(Throwable e) { failure[0]=e; }
            });
            test.waitForIdleSync();
            if(failure[0]!=null) throw new AssertionError(failure[0]);
        });
    }
    private void storageCase(String name,Case body) {
        check(name, () -> {
            owner="redesign-"+UUID.randomUUID(); store=new RecordingStore(test.getTargetContext(),owner);
            stored=store.create("Встреча — 日本語 🎙", ".wav"); RecordingStore.Entry f=fixture();
            stored.segments=f.segments; stored.durationMs=f.durationMs; stored.createdAt=f.createdAt; stored.status=f.status; stored.speakerCount=2;
            File directory=new File(stored.audioPath).getParentFile();
            try { touch(new File(stored.audioPath)); store.save(stored); body.run(); }
            finally { File[] files=directory.listFiles(); if(files!=null) for(File file:files) file.delete(); directory.delete(); }
        });
    }
    private RecordingStore.Entry reload() { return new RecordingStore(test.getTargetContext(),owner).list().get(0); }
    private void attach() {
        android.view.WindowInsets insets=host.getWindow().getDecorView().getRootWindowInsets();
        if(insets!=null) {
            android.graphics.Insets safe=insets.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
            ui.setPadding(safe.left,safe.top,safe.right,safe.bottom);
        }
        host.setContentView(ui);
    }
    private void captureStates() throws Exception {
        for(float scale:new float[]{1,2}) for(String state:new String[]{"empty","library","transcript","recording"}) {
            test.runOnMainSync(() -> {
                Configuration config=new Configuration(host.getResources().getConfiguration()); config.fontScale=scale;
                Context context=new ContextThemeWrapper(host.createConfigurationContext(config),R.style.Theme_VoiceSpace_Workspace);
                spy=new Spy(); ui=new RecordingsView(context,"Тест",spy); attach();
                if(state.equals("library"))ui.render(Collections.singletonList(fixture()),false,0,0);
                if(state.equals("transcript"))ui.showTranscript(fixture());
                if(state.equals("recording"))ui.render(Collections.emptyList(),true,65000,.6f);
            });
            test.waitForIdleSync(); android.os.SystemClock.sleep(500);
            Bitmap bitmap=test.getUiAutomation().takeScreenshot();
            File file=new File(test.getTargetContext().getExternalFilesDir(null),"redesign-"+state+"-font"+(int)(scale*100)+".png");
            try(FileOutputStream output=new FileOutputStream(file)){bitmap.compress(Bitmap.CompressFormat.PNG,100,output);}finally{bitmap.recycle();}
            if(state.equals("recording") && scale==2) {
                test.runOnMainSync(() -> type(ui,android.widget.ScrollView.class).fullScroll(View.FOCUS_DOWN));
                test.waitForIdleSync(); android.os.SystemClock.sleep(500);
                Bitmap scrolled=test.getUiAutomation().takeScreenshot();
                try(FileOutputStream output=new FileOutputStream(new File(file.getParentFile(),"redesign-recording-font200-scrolled.png"))){scrolled.compress(Bitmap.CompressFormat.PNG,100,output);}finally{scrolled.recycle();}
            }
        }
    }
    private static void touch(File file) throws Exception { try(FileOutputStream out=new FileOutputStream(file)) { out.write(new byte[44]); } }
    private static void write(File file,String text) throws Exception { try(FileOutputStream out=new FileOutputStream(file)) { out.write(text.getBytes(StandardCharsets.UTF_8)); } }
    private static RecordingStore.Entry fixture() {
        RecordingStore.Entry e=new RecordingStore.Entry(); e.id="fixture-redesign"; e.title="Проверка интерфейса · тест";
        e.createdAt=1700000000000L; e.durationMs=23000; e.status="completed";
        e.segments.add(segment(1000,6500,"1","Первый фрагмент."));
        e.segments.add(segment(8000,12000,"2","Второй фрагмент."));
        e.segments.add(segment(15000,19000,"1","Третий фрагмент.")); return e;
    }
    private static RecordingStore.Segment segment(long start,long end,String speaker,String text) {
        RecordingStore.Segment s=new RecordingStore.Segment(); s.startMs=start; s.endMs=end; s.speaker=speaker; s.text=text; return s;
    }
    private void layout() {
        View content=host.findViewById(android.R.id.content);
        int width=content.getWidth(),height=content.getHeight();
        if(width==0) width=host.getResources().getDisplayMetrics().widthPixels;
        if(height==0) height=host.getResources().getDisplayMetrics().heightPixels;
        ui.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));
        ui.layout(0,0,width,height);
    }
    private Bitmap draw() { layout(); Bitmap b=Bitmap.createBitmap(ui.getWidth(),ui.getHeight(),Bitmap.Config.ARGB_8888); ui.draw(new Canvas(b)); return b; }
    private void screenshot(String name) throws Exception {
        Bitmap b=draw(); try(FileOutputStream out=new FileOutputStream(new File(test.getTargetContext().getExternalFilesDir(null),name+".png"))) { b.compress(Bitmap.CompressFormat.PNG,100,out); } finally { b.recycle(); }
    }
    private static String[] dock() { return new String[]{"Список записей","Начать запись","Импортировать аудио"}; }
    private void dockBounds() {
        layout(); List<Rect> bounds=new ArrayList<>(); float density=ui.getResources().getDisplayMetrics().density;
        for(String name:dock()) {
            View v=need(name); Rect r=new Rect();
            require(v.getWidth()>=48*density-1 && v.getHeight()>=48*density-1,name+" target too small");
            require(v.getGlobalVisibleRect(r) && r.width()==v.getWidth() && r.height()==v.getHeight(),name+" clipped");
            for(Rect previous:bounds) require(!Rect.intersects(previous,r),"dock targets overlap"); bounds.add(r);
        }
    }
    private void textFits(View root) {
        for(TextView v:texts(root)) {
            if(!v.isShown() || v.getText().length()==0) continue;
            require(v.getLayout()!=null,"missing text layout: "+v.getText());
            int width=v.getWidth()-v.getCompoundPaddingLeft()-v.getCompoundPaddingRight();
            for(int i=0;i<v.getLineCount();i++) {
                require(v.getLayout().getEllipsisCount(i)==0,"ellipsized: "+v.getText());
                require(v.getLayout().getLineMax(i)<=width+2,"horizontal clipping: "+v.getText());
            }
            require(v.getLayout().getHeight()<=v.getHeight()-v.getCompoundPaddingTop()-v.getCompoundPaddingBottom()+2,"vertical clipping: "+v.getText());
        }
    }
    private static void tap(View view) {
        long now=android.os.SystemClock.uptimeMillis();
        MotionEvent down=MotionEvent.obtain(now,now,MotionEvent.ACTION_DOWN,view.getWidth()/2f,view.getHeight()/2f,0);
        MotionEvent up=MotionEvent.obtain(now,now+10,MotionEvent.ACTION_UP,view.getWidth()/2f,view.getHeight()/2f,0);
        try { view.dispatchTouchEvent(down); view.dispatchTouchEvent(up); } finally { down.recycle(); up.recycle(); }
    }
    private View find(String value) { View control=description(ui,value); return control!=null?control:find(ui,value); }
    private static View description(View root,String text) {
        if(text.contentEquals(root.getContentDescription()==null?"":root.getContentDescription()))return root;
        if(root instanceof ViewGroup)for(int i=0;i<((ViewGroup)root).getChildCount();i++){View v=description(((ViewGroup)root).getChildAt(i),text);if(v!=null)return v;}
        return null;
    }
    private View need(String value) { View v=find(value); require(v!=null,"missing control/text: "+value); return v; }
    private static View find(View root,String text) {
        if(text.contentEquals(root.getContentDescription()==null?"":root.getContentDescription())) return root;
        if(root instanceof TextView && text.contentEquals(((TextView)root).getText())) return root;
        if(root instanceof ViewGroup) for(int i=0;i<((ViewGroup)root).getChildCount();i++) { View v=find(((ViewGroup)root).getChildAt(i),text); if(v!=null)return v; }
        return null;
    }
    private boolean contains(String text) { for(TextView v:texts(ui)) if(v.getText().toString().contains(text))return true; return false; }
    private static List<TextView> texts(View root) {
        List<TextView> out=new ArrayList<>(); if(root instanceof TextView)out.add((TextView)root);
        if(root instanceof ViewGroup)for(int i=0;i<((ViewGroup)root).getChildCount();i++)out.addAll(texts(((ViewGroup)root).getChildAt(i))); return out;
    }
    private static <T> T type(View root,Class<T> klass) {
        if(klass.isInstance(root))return klass.cast(root);
        if(root instanceof ViewGroup)for(int i=0;i<((ViewGroup)root).getChildCount();i++){T v=type(((ViewGroup)root).getChildAt(i),klass);if(v!=null)return v;} return null;
    }
    private List<View> rows() { List<View> result=new ArrayList<>(); collectRows(ui,result); return result; }
    private static void collectRows(View root,List<View> result) {
        if(root.getContentDescription()!=null && root.getContentDescription().toString().endsWith("Открыть запись"))result.add(root);
        if(root instanceof ViewGroup)for(int i=0;i<((ViewGroup)root).getChildCount();i++)collectRows(((ViewGroup)root).getChildAt(i),result);
    }
    private List<String> bodyOrder() {
        List<String> out=new ArrayList<>(); for(TextView t:texts(ui))if(t.isTextSelectable())out.add(t.getText().toString()); return out;
    }
    private static void require(boolean valid,String detail) { if(!valid)throw new AssertionError(detail); }
    private static final class Spy implements RecordingsView.Actions {
        int record,imported,open,play,transcribe,models,signout,leave; String id; long position=-1;
        public void leaveTranscript(){leave++;}
        public void record(){record++;} public void importAudio(){imported++;} public void signOut(){signout++;}
        public void openRecording(String id){open++;this.id=id;}
        public void playRecording(String id,long position){play++;this.id=id;this.position=position;}
        public void transcribe(String id){transcribe++;this.id=id;} public void models(){models++;}
        int total(){return record+imported+open+play+transcribe+models+signout;}
    }
}
