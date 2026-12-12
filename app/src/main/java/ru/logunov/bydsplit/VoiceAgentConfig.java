package ru.logunov.bydsplit;

import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import okhttp3.HttpUrl;

final class VoiceAgentConfig implements VoiceAgent.Config {
    static final String DEFAULT_URL="https://api.deepseek.com/chat/completions";
    static final String DEFAULT_MODEL="deepseek-flash";
    private static final String ALIAS="byd_split_voice_agent_v1";
    final SharedPreferences prefs;
    VoiceAgentConfig(Context c){prefs=c.getSharedPreferences("voice_agent",0);}
    public String url(){return prefs.getString("url",DEFAULT_URL);}
    public String model(){return prefs.getString("model",DEFAULT_MODEL);}
    public boolean enabled(){return prefs.getBoolean("enabled",false);}
    private SecretKey key()throws Exception{
        KeyStore s=KeyStore.getInstance("AndroidKeyStore");s.load(null);
        if(!s.containsAlias(ALIAS)){KeyGenerator g=KeyGenerator.getInstance("AES","AndroidKeyStore");g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());g.generateKey();}
        return (SecretKey)s.getKey(ALIAS,null);
    }
    public String token()throws Exception{
        if(!prefs.contains("cipher"))return "";
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(prefs.getString("iv",""),Base64.NO_WRAP)));
        return new String(c.doFinal(Base64.decode(prefs.getString("cipher",""),Base64.NO_WRAP)),java.nio.charset.StandardCharsets.UTF_8);
    }
    void save(String url,String model,String token,boolean enabled)throws Exception{
        if(!enabled){prefs.edit().putBoolean("enabled",false).commit();return;}
        HttpUrl u=HttpUrl.parse(url);
        if(u==null||!u.isHttps()||!u.username().isEmpty()||!u.password().isEmpty()||u.query()!=null||u.fragment()!=null)throw new IllegalArgumentException("Нужен полный HTTPS-адрес chat/completions без пароля и параметров");
        if(model.trim().isEmpty())throw new IllegalArgumentException("Укажите идентификатор модели с поддержкой инструментов");
        if(token.isEmpty())token=token();
        if(token.isEmpty())throw new IllegalArgumentException("Введите API-ключ");
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());byte[] encrypted=c.doFinal(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if(!prefs.edit().putString("url",u.toString()).putString("model",model.trim()).putBoolean("enabled",enabled).putString("cipher",Base64.encodeToString(encrypted,Base64.NO_WRAP)).putString("iv",Base64.encodeToString(c.getIV(),Base64.NO_WRAP)).commit())throw new IllegalStateException("Не удалось сохранить подключение");
    }
    void clear(){prefs.edit().clear().commit();try{KeyStore s=KeyStore.getInstance("AndroidKeyStore");s.load(null);s.deleteEntry(ALIAS);}catch(Exception ignored){}}
}
