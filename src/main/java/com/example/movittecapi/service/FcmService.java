package com.example.movittecapi.service;

import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Envía notificaciones push con Firebase Cloud Messaging (API HTTP v1) usando solo el JDK.
 * Las credenciales (JSON de la cuenta de servicio) se leen SOLO de la variable de entorno
 * FIREBASE_CREDENCIALES. Si no existe, las notificaciones quedan apagadas y el resto de la API funciona igual.
 */
@Service
public class FcmService {

    public enum Resultado { OK, TOKEN_INVALIDO, ERROR }

    private final String correoCuenta;
    private final String proyecto;
    private final String urlToken;
    private final PrivateKey clave;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private String accesoToken;
    private long accesoVence;

    public FcmService() {
        String json = System.getenv("FIREBASE_CREDENCIALES");
        String c = null, p = null, u = null;
        PrivateKey k = null;
        if (json != null && !json.isBlank()) {
            try {
                c = campo(json, "client_email");
                p = campo(json, "project_id");
                u = campo(json, "token_uri");
                if (u == null) u = "https://oauth2.googleapis.com/token";
                k = leerClave(campo(json, "private_key"));
            } catch (Exception e) {
                System.err.println("[FCM] FIREBASE_CREDENCIALES no se pudo leer: " + e.getMessage());
                c = null;
            }
        }
        correoCuenta = c;
        proyecto = p;
        urlToken = u;
        clave = k;
        System.out.println(configurado()
                ? "[FCM] Notificaciones push activas (proyecto " + proyecto + ")"
                : "[FCM] Sin FIREBASE_CREDENCIALES: notificaciones push apagadas");
    }

    public boolean configurado() {
        return correoCuenta != null && proyecto != null && clave != null;
    }

    /** Manda un mensaje solo de datos (la app arma la notificación) con prioridad alta. */
    public Resultado enviar(String tokenDispositivo, Map<String, String> datos) {
        if (!configurado()) return Resultado.ERROR;
        try {
            String cuerpo = "{\"message\":{\"token\":" + str(tokenDispositivo)
                    + ",\"data\":" + mapa(datos)
                    + ",\"android\":{\"priority\":\"HIGH\",\"ttl\":\"86400s\"}}}";
            HttpResponse<String> r = http.send(
                    HttpRequest.newBuilder(URI.create(
                                    "https://fcm.googleapis.com/v1/projects/" + proyecto + "/messages:send"))
                            .timeout(Duration.ofSeconds(15))
                            .header("Authorization", "Bearer " + acceso())
                            .header("Content-Type", "application/json; charset=UTF-8")
                            .POST(HttpRequest.BodyPublishers.ofString(cuerpo))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            int s = r.statusCode();
            if (s >= 200 && s < 300) return Resultado.OK;
            if (s == 404 || r.body().contains("UNREGISTERED")) return Resultado.TOKEN_INVALIDO;
            if (s == 400 && r.body().contains("INVALID_ARGUMENT") && r.body().contains("token")) {
                return Resultado.TOKEN_INVALIDO;
            }
            System.err.println("[FCM] envío falló " + s + ": " + r.body());
            if (s == 401) invalidarAcceso();
            return Resultado.ERROR;
        } catch (Exception e) {
            System.err.println("[FCM] error al enviar: " + e.getMessage());
            return Resultado.ERROR;
        }
    }

    // ------------------------------------------------------------ autenticación (JWT RS256 → access token)

    private synchronized void invalidarAcceso() {
        accesoToken = null;
    }

    private synchronized String acceso() throws Exception {
        long ahora = System.currentTimeMillis() / 1000;
        if (accesoToken != null && ahora < accesoVence - 300) return accesoToken;

        String cabecera = b64("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String reclamos = b64(("{\"iss\":" + str(correoCuenta)
                + ",\"scope\":\"https://www.googleapis.com/auth/firebase.messaging\""
                + ",\"aud\":" + str(urlToken)
                + ",\"iat\":" + ahora + ",\"exp\":" + (ahora + 3600) + "}").getBytes(StandardCharsets.UTF_8));
        Signature firma = Signature.getInstance("SHA256withRSA");
        firma.initSign(clave);
        firma.update((cabecera + "." + reclamos).getBytes(StandardCharsets.US_ASCII));
        String jwt = cabecera + "." + reclamos + "." + b64(firma.sign());

        String form = "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
                + "&assertion=" + URLEncoder.encode(jwt, StandardCharsets.UTF_8);
        HttpResponse<String> r = http.send(
                HttpRequest.newBuilder(URI.create(urlToken))
                        .timeout(Duration.ofSeconds(15))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(form))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) {
            throw new IllegalStateException("Google respondió " + r.statusCode() + ": " + r.body());
        }
        String t = campo(r.body(), "access_token");
        Matcher m = Pattern.compile("\"expires_in\"\\s*:\\s*(\\d+)").matcher(r.body());
        long dura = m.find() ? Long.parseLong(m.group(1)) : 3600;
        if (t == null) throw new IllegalStateException("Respuesta sin access_token");
        accesoToken = t;
        accesoVence = ahora + dura;
        return t;
    }

    // ------------------------------------------------------------ utilidades (sin librerías de JSON)

    private static String b64(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static PrivateKey leerClave(String pem) throws Exception {
        if (pem == null) throw new IllegalArgumentException("falta private_key");
        String limpio = pem.replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        return KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(limpio)));
    }

    /** Lee un campo de texto de primer nivel: "nombre": "valor" (con escapes JSON). */
    static String campo(String json, String nombre) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(nombre) + "\"\\s*:\\s*\"((?:[^\"\\\\]++|\\\\.)*+)\"").matcher(json);
        return m.find() ? desescapar(m.group(1)) : null;
    }

    private static String desescapar(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch != '\\' || i + 1 >= s.length()) {
                sb.append(ch);
                continue;
            }
            char n = s.charAt(++i);
            switch (n) {
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case 'u' -> {
                    sb.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                    i += 4;
                }
                default -> sb.append(n); // \" \\ \/
            }
        }
        return sb.toString();
    }

    private static String str(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        return sb.append('"').toString();
    }

    private static String mapa(Map<String, String> m) {
        StringBuilder sb = new StringBuilder("{");
        boolean primero = true;
        for (Map.Entry<String, String> e : new LinkedHashMap<>(m).entrySet()) {
            if (!primero) sb.append(',');
            primero = false;
            sb.append(str(e.getKey())).append(':').append(str(e.getValue()));
        }
        return sb.append('}').toString();
    }
}
