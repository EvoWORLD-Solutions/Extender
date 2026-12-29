package com.compat10.hello;

import android.app.Activity;
import android.graphics.Bitmap;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.net.InetAddress;
import java.net.URL;
import java.util.Arrays;

import javax.net.ssl.HttpsURLConnection;

// check network step by step (logcat), then open page in WebView
public class WebActivity extends Activity {
    private static final String PAGE = "https://www.whatismybrowser.com/";
    private TextView mStatus;
    private WebView mWeb;
    private ConnectivityManager.NetworkCallback mCallback;

    private void status(String s) {
        Log.i(App.TAG, "web: " + s);
        runOnUiThread(() -> mStatus.setText(s));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        mStatus = new TextView(this);
        mStatus.setPadding(24, 12, 24, 12);
        root.addView(mStatus);
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 24) network();
        new Thread(this::checks, "network checks").start();
        final long start = System.nanoTime();
        try {
            mWeb = new WebView(this);
        } catch (Throwable t) {
            Log.e(App.TAG, "no WebView", t);
            status("no WebView: " + t);
            return;
        }
        Log.i(App.TAG, "web: WebView created in " + (System.nanoTime() - start) / 1000000 + " ms, "
                + mWeb.getSettings().getUserAgentString());
        mWeb.getSettings().setJavaScriptEnabled(true);
        mWeb.getSettings().setDomStorageEnabled(true);
        mWeb.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(ConsoleMessage m) {
                Log.i(App.TAG, "web console: " + m.message());
                return true;
            }
        });
        mWeb.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView view, String url, Bitmap icon) { status("loading " + url); }

            @Override public void onPageFinished(WebView view, String url) {
                status("finished after " + (System.nanoTime() - start) / 1000000 + " ms: " + view.getTitle());
                if (url.startsWith("chrome:")) mWeb.evaluateJavascript(GPU_REPORT, null);
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest r, WebResourceError e) {
                if (Build.VERSION.SDK_INT >= 23) {
                    Log.w(App.TAG, "web: error " + e.getErrorCode() + " " + e.getDescription() + " " + r.getUrl());
                }
            }
        });
        root.addView(mWeb, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        final String url = getIntent().getDataString();
        if ("test:gpu".equals(url)) mWeb.loadDataWithBaseURL("https://compat10.test/", GPU_TEST, "text/html", "utf-8", null);
        else mWeb.loadUrl(url != null ? url : PAGE);
    }

    // chrome://gpu has no script in WebView. ask browser part for same data and log it
    private static final String GPU_REPORT = "(function(){var show=function(p,v){if(v&&typeof v=='object'){for(var k in v)"
            + "show(p+(p?'.':'')+k,v[k])}else console.log('gpu '+p+' = '+v)};"
            + "window.browserBridge={onGpuInfoUpdate:function(i){show('',i)},onCallAsyncReply:function(i,v){show('reply',v)}};"
            + "try{chrome.send('browserBridgeInitialized');chrome.send('callAsync',['1','requestClientInfo'])}"
            + "catch(e){console.log('gpu '+e)}})()";

    // WebGL 1 and 2, moving scene in each and in 2D canvas. frame rate in log every 2 s
    private static final String GPU_TEST = "<meta name=viewport content='width=device-width'><body style='margin:8px;font:14px sans-serif'>"
            + "<div id=o></div><script>"
            + "function say(s){o.innerHTML+=s+'<br>';console.log('gpu '+s)}"
            + "function canvas(n){var c=document.createElement('canvas');c.width=1000;c.height=500;c.style='width:100%;display:block;margin:4px 0';"
            + "document.body.appendChild(c);return c}"
            + "var draws=[];"
            + "['webgl','webgl2'].forEach(function(k){var c=canvas(k),g=c.getContext(k,{failIfMajorPerformanceCaveat:true});"
            + "if(!g){say(k+': not on the GPU, software: '+!!canvas(k).getContext(k));return}"
            + "var d=g.getExtension('WEBGL_debug_renderer_info');"
            + "say(k+': '+g.getParameter(g.VERSION)+', '+(d?g.getParameter(d.UNMASKED_RENDERER_WEBGL):'?'));"
            + "function sh(t,s){var x=g.createShader(t);g.shaderSource(x,s);g.compileShader(x);"
            + "if(!g.getShaderParameter(x,g.COMPILE_STATUS))say(k+' shader: '+g.getShaderInfoLog(x));return x}"
            + "var p=g.createProgram();g.attachShader(p,sh(g.VERTEX_SHADER,'attribute vec2 a;varying vec2 v;void main(){v=a;gl_Position=vec4(a,0.,1.);}'));"
            + "g.attachShader(p,sh(g.FRAGMENT_SHADER,'precision highp float;varying vec2 v;uniform float t;void main(){"
            + "float r=length(v*vec2(2.,1.));float a=atan(v.y,v.x*2.);float w=.5+.5*sin(12.*r-t*4.+3.*a);"
            + "gl_FragColor=vec4(w,.5+.5*sin(t+r*5.),1.-w,1.);}'));"
            + "g.linkProgram(p);g.useProgram(p);g.bindBuffer(g.ARRAY_BUFFER,g.createBuffer());"
            + "g.bufferData(g.ARRAY_BUFFER,new Float32Array([-1,-1,3,-1,-1,3]),g.STATIC_DRAW);"
            + "g.enableVertexAttribArray(0);g.bindAttribLocation(p,0,'a');g.linkProgram(p);g.useProgram(p);"
            + "g.vertexAttribPointer(0,2,g.FLOAT,false,0,0);var u=g.getUniformLocation(p,'t');"
            + "draws.push(function(t){g.uniform1f(u,t);g.drawArrays(g.TRIANGLES,0,3)})});"
            + "var c2=canvas('2d').getContext('2d');draws.push(function(t){c2.fillStyle='#fff';c2.fillRect(0,0,1000,500);"
            + "for(var i=0;i<400;i++){c2.fillStyle='hsl('+i+',80%,50%)';c2.beginPath();"
            + "c2.arc(500+450*Math.sin(t+i),250+220*Math.cos(t*1.3+i*2),16,0,7);c2.fill()}});"
            + "var n=0,l=performance.now();function f(now){draws.forEach(function(d){d(now/1000)});n++;"
            + "if(now-l>2000){console.log('gpu fps '+(n*1000/(now-l)).toFixed(1));n=0;l=now}requestAnimationFrame(f)}requestAnimationFrame(f);"
            + "</script>";

    private void network() {
        final ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        try {
            final Network n = cm.getActiveNetwork();
            Log.i(App.TAG, "web: network " + n + " " + cm.getActiveNetworkInfo());
            Log.i(App.TAG, "web: " + cm.getNetworkCapabilities(n));
            Log.i(App.TAG, "web: " + cm.getLinkProperties(n));
            mCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { Log.i(App.TAG, "web: callback available " + n); }

                @Override public void onLost(Network n) { Log.i(App.TAG, "web: callback lost " + n); }

                @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities c) {
                    Log.i(App.TAG, "web: callback capabilities " + n);
                }

                @Override public void onLinkPropertiesChanged(Network n, LinkProperties p) {
                    Log.i(App.TAG, "web: callback link " + p.getInterfaceName());
                }
            };
            cm.registerDefaultNetworkCallback(mCallback);
        } catch (Throwable t) {
            Log.e(App.TAG, "web: network state", t);
        }
    }

    private void checks() {
        try {
            Log.i(App.TAG, "web: address " + Arrays.toString(InetAddress.getAllByName("www.whatismybrowser.com")));
            final HttpsURLConnection c =
                    (HttpsURLConnection) new URL("https://www.google.com/generate_204").openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            Log.i(App.TAG, "web: https answer " + c.getResponseCode() + " with " + c.getCipherSuite());
            c.disconnect();
        } catch (Throwable t) {
            Log.e(App.TAG, "web: https check", t);
        }
    }

    @Override public void onBackPressed() {
        if (mWeb != null && mWeb.canGoBack()) mWeb.goBack(); else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (mCallback != null) getSystemService(ConnectivityManager.class).unregisterNetworkCallback(mCallback);
        if (mWeb != null) {
            if (mWeb.getParent() != null) ((LinearLayout) mWeb.getParent()).removeView(mWeb);
            mWeb.destroy();
        }
    }
}
