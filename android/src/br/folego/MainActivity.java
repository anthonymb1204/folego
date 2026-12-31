// Fôlego no celular, como app: acha sozinho o PC com o Fôlego na rede Wi-Fi (porta 47474) e abre o
// painel do PC numa WebView. O painel em si (pareamento, cards, botões) é o mesmo celular.html que o PC
// serve; o app só cuida de achar o PC, lembrar dele e procurar de novo se o endereço mudar.
package br.folego;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.HttpURLConnection;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    static final int PORTA = 47474;
    static final int ROXO = 0xff8b7cf6, TEXTO = 0xfff2f1fa, APAGADO = 0xffa8a6c0, FUNDO = 0xff0e0c18, CARD = 0xff1a1730;

    final Handler ui = new Handler(Looper.getMainLooper());
    SharedPreferences prefs;
    WebView web;
    ScrollView tela;
    TextView status;
    LinearLayout lista;
    EditText campo;
    volatile int busca;   // cada busca nova invalida as anteriores

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("folego", MODE_PRIVATE);

        FrameLayout raiz = new FrameLayout(this);
        raiz.setBackgroundColor(FUNDO);
        web = new WebView(this);
        web.setBackgroundColor(FUNDO);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);   // o token do pareamento fica no localStorage
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        web.setWebViewClient(new Cliente());
        web.setVisibility(View.GONE);
        raiz.addView(web);
        raiz.addView(tela = montarTela());
        setContentView(raiz);

        if (!abrirLink(getIntent())) {
            String pc = prefs.getString("pc", null);
            if (pc != null) conferir(pc); else procurar("Procurando o PC com o Fôlego na sua rede Wi-Fi…");
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        abrirLink(i);
    }

    @Override
    public void onBackPressed() {
        if (web.getVisibility() == View.VISIBLE && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override protected void onResume() { super.onResume(); web.onResume(); }
    @Override protected void onPause() { web.onPause(); super.onPause(); }

    // Aberto pelo QR code do PC: http://<ip>:47474/#c=123456
    boolean abrirLink(Intent i) {
        Uri u = i == null ? null : i.getData();
        if (u == null || !"http".equals(u.getScheme()) || u.getPort() != PORTA || u.getHost() == null) return false;
        abrir(u.getHost(), u.toString());
        return true;
    }

    void abrir(String host, String url) {
        busca++;
        prefs.edit().putString("pc", host).apply();
        tela.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        web.loadUrl(url != null ? url : "http://" + host + ":" + PORTA + "/");
    }

    void mostrarTela(String msg) {
        web.setVisibility(View.GONE);
        web.loadUrl("about:blank");
        tela.setVisibility(View.VISIBLE);
        status.setText(msg);
    }

    // PC salvo: confere se ainda responde; se não (o IP pode ter mudado), procura na rede.
    void conferir(final String host) {
        final int minha = ++busca;
        mostrarTela("Conectando no PC (" + host + ")…");
        lista.removeAllViews();
        new Thread(new Runnable() { public void run() {
            final boolean ok = ehFolego(host, 2500);
            ui.post(new Runnable() { public void run() {
                if (minha != busca) return;
                if (ok) abrir(host, null);
                else procurar("O PC não respondeu no endereço de antes. Procurando de novo…");
            }});
        }}).start();
    }

    // Varre a rede local (a.b.c.1 até a.b.c.254) atrás da porta do Fôlego.
    void procurar(String msg) {
        final int minha = ++busca;
        mostrarTela(msg);
        lista.removeAllViews();
        new Thread(new Runnable() { public void run() {
            List<String> meus = ipsLocais();
            final List<String> achados = Collections.synchronizedList(new ArrayList<String>());
            ExecutorService pool = Executors.newFixedThreadPool(48);
            for (String meu : meus) {
                String prefixo = meu.substring(0, meu.lastIndexOf('.') + 1);
                for (int n = 1; n <= 254; n++) {
                    final String ip = prefixo + n;
                    if (ip.equals(meu)) continue;
                    pool.execute(new Runnable() { public void run() {
                        if (minha != busca) return;
                        if (portaAberta(ip, 600) && ehFolego(ip, 2000)) {
                            achados.add(ip);
                            ui.post(new Runnable() { public void run() { if (minha == busca) adicionarPc(ip); } });
                        }
                    }});
                }
            }
            pool.shutdown();
            try { pool.awaitTermination(60, TimeUnit.SECONDS); } catch (InterruptedException e) { }
            final boolean semRede = meus.isEmpty();
            ui.post(new Runnable() { public void run() {
                if (minha != busca) return;
                if (achados.size() == 1) abrir(achados.get(0), null);
                else if (achados.size() > 1) status.setText("Achei " + achados.size() + " PCs com o Fôlego. Qual é o seu?");
                else if (semRede) status.setText("O celular não está em nenhuma rede Wi-Fi. Conecte no mesmo Wi-Fi do PC e toque em Procurar de novo.");
                else status.setText("Não achei o PC.\n\nConfira se:\n• o Fôlego está aberto no PC;\n• no Fôlego, em Ajustes, a opção \"No celular\" está ligada;\n• o celular está no mesmo Wi-Fi do PC.\n\nOu digite abaixo o endereço que aparece no PC (Ajustes → No celular).");
            }});
        }}).start();
    }

    static List<String> ipsLocais() {
        List<String> r = new ArrayList<String>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses()))
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) r.add(a.getHostAddress());
            }
        } catch (Exception e) { }
        return r;
    }

    static boolean portaAberta(String ip, int ms) {
        Socket s = new Socket();
        try { s.connect(new InetSocketAddress(ip, PORTA), ms); return true; }
        catch (Exception e) { return false; }
        finally { try { s.close(); } catch (Exception e) { } }
    }

    // Confere que quem responde é mesmo o Fôlego (o manifest.json do painel).
    static boolean ehFolego(String host, int ms) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL("http://" + host + ":" + PORTA + "/manifest.json").openConnection();
            c.setConnectTimeout(ms);
            c.setReadTimeout(ms);
            if (c.getResponseCode() != 200) return false;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) > 0 && out.size() < 16384) out.write(buf, 0, n);
            String j = out.toString("UTF-8");
            return j.contains("start_url") && (j.contains("Fôlego") || j.contains("F\\u00f4lego"));
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    void adicionarPc(final String ip) {
        Button b = botao("PC em " + ip, false);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { abrir(ip, null); } });
        lista.addView(b, linha(12));
    }

    class Cliente extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            if (u.getPort() == PORTA) return false;
            try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception e) { }
            return true;
        }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (r.isForMainFrame() && web.getVisibility() == View.VISIBLE)
                procurar("Perdi o contato com o PC. Procurando de novo…");
        }
    }

    // ---- tela de procurar o PC (feita em código, sem XML) ----

    ScrollView montarTela() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        int p = dp(28);
        c.setPadding(p, dp(64), p, p);

        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        c.addView(logo, new LinearLayout.LayoutParams(dp(88), dp(88)));

        TextView titulo = new TextView(this);
        titulo.setText("Fôlego");
        titulo.setTextColor(TEXTO);
        titulo.setTextSize(30);
        titulo.setTypeface(Typeface.DEFAULT_BOLD);
        titulo.setGravity(Gravity.CENTER);
        c.addView(titulo, linha(12));

        status = new TextView(this);
        status.setTextColor(APAGADO);
        status.setTextSize(16);
        status.setLineSpacing(0, 1.2f);
        c.addView(status, linha(24));

        lista = new LinearLayout(this);
        lista.setOrientation(LinearLayout.VERTICAL);
        c.addView(lista, linha(4));

        Button denovo = botao("Procurar de novo", true);
        denovo.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            procurar("Procurando o PC com o Fôlego na sua rede Wi-Fi…");
        }});
        c.addView(denovo, linha(20));

        TextView ou = new TextView(this);
        ou.setText("Ou digite o endereço do PC:");
        ou.setTextColor(APAGADO);
        ou.setTextSize(14);
        c.addView(ou, linha(32));

        campo = new EditText(this);
        campo.setHint("ex.: 192.168.0.10");
        campo.setHintTextColor(0xff706e8a);
        campo.setTextColor(TEXTO);
        campo.setSingleLine(true);
        campo.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        campo.setImeOptions(EditorInfo.IME_ACTION_GO);
        campo.setBackground(fundo(CARD, 0x33ffffff));
        campo.setPadding(dp(16), dp(12), dp(16), dp(12));
        c.addView(campo, linha(8));

        Button conectar = botao("Conectar", false);
        View.OnClickListener ir = new View.OnClickListener() { public void onClick(View v) { conectarDigitado(); } };
        conectar.setOnClickListener(ir);
        campo.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int a, android.view.KeyEvent e) { conectarDigitado(); return true; }
        });
        c.addView(conectar, linha(10));

        sv.addView(c);
        return sv;
    }

    void conectarDigitado() {
        String t = campo.getText().toString().trim().replace("http://", "").replace("https://", "");
        int barra = t.indexOf('/');
        if (barra >= 0) t = t.substring(0, barra);
        int dois = t.indexOf(':');
        if (dois >= 0) t = t.substring(0, dois);
        if (t.length() == 0) return;
        conferir(t);
    }

    Button botao(String texto, boolean cheio) {
        Button b = new Button(this);
        b.setText(texto);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(cheio ? Color.WHITE : TEXTO);
        b.setBackground(fundo(cheio ? ROXO : CARD, cheio ? 0 : 0x33ffffff));
        b.setPadding(dp(16), dp(14), dp(16), dp(14));
        b.setStateListAnimator(null);
        return b;
    }

    GradientDrawable fundo(int cor, int borda) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(cor);
        g.setCornerRadius(dp(14));
        if (borda != 0) g.setStroke(dp(1), borda);
        return g;
    }

    LinearLayout.LayoutParams linha(int topo) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topo);
        return lp;
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
