package com.example.movittecapi.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Detecta partidos programados nuevos o reprogramados (fecha/hora/lugar distintos a lo ya avisado)
 * y manda un push a los jugadores de los dos equipos.
 * Los partidos los crea NetBeans directo en la base, por eso la API los detecta revisando la tabla.
 */
@Service
public class NotificacionPartidosService {

    public record Resumen(int partidosAvisados, int pushEnviados, String nota) {
    }

    private record Aviso(int partidoId, String titulo, String texto) {
    }

    private static final DateTimeFormatter DIA =
            DateTimeFormatter.ofPattern("EEE d 'de' MMM", Locale.forLanguageTag("es-MX"));

    @PersistenceContext
    private EntityManager em;

    private final FcmService fcm;

    public NotificacionPartidosService(FcmService fcm) {
        this.fcm = fcm;
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public Resumen revisar() {
        if (!fcm.configurado()) return new Resumen(0, 0, "Push apagado: falta FIREBASE_CREDENCIALES");

        // si el programador y el admin revisan a la vez, el segundo espera a que el primero termine (y confirme)
        em.createNativeQuery("SELECT pg_advisory_xact_lock(7001)").getResultList();

        // limpieza: celulares que no se han abierto en 90 días
        em.createNativeQuery("DELETE FROM dispositivos WHERE actualizado < now() - interval '90 days'")
                .executeUpdate();

        List<Object[]> partidos = em.createNativeQuery(
                "SELECT p.id, COALESCE(p.fecha::text, ''), COALESCE(to_char(p.hora, 'HH24:MI'), ''), "
                        + "COALESCE(p.lugar, ''), p.equipo_local_id, p.equipo_visitante_id, "
                        + "COALESCE(el.nombre, 'Por definir'), COALESCE(ev.nombre, 'Por definir') "
                        + "FROM partidos p "
                        + "LEFT JOIN equipos el ON el.id = p.equipo_local_id "
                        + "LEFT JOIN equipos ev ON ev.id = p.equipo_visitante_id "
                        + "WHERE lower(p.estado) = 'programado' "
                        + "AND (p.fecha IS NULL OR p.fecha >= current_date)").getResultList();

        Map<Integer, String> avisados = new HashMap<>();
        for (Object[] f : (List<Object[]>) em.createNativeQuery(
                "SELECT partido_id, firma FROM partido_notificado").getResultList()) {
            avisados.put(((Number) f[0]).intValue(), String.valueOf(f[1]));
        }
        boolean inicializado = avisados.containsKey(0);

        Map<String, List<Aviso>> porToken = new LinkedHashMap<>();
        Map<Integer, String> porGuardar = new LinkedHashMap<>();
        int cambiados = 0;

        for (Object[] f : partidos) {
            int id = ((Number) f[0]).intValue();
            String fecha = String.valueOf(f[1]);
            String hora = String.valueOf(f[2]);
            String lugar = String.valueOf(f[3]);
            String firma = fecha + "|" + hora + "|" + lugar;
            String antes = avisados.get(id);
            if (firma.equals(antes)) continue;

            porGuardar.put(id, firma);
            if (!inicializado) continue; // primera vez: solo se registra lo existente

            boolean nuevo = antes == null;
            cambiados++;
            Integer localId = f[4] == null ? null : ((Number) f[4]).intValue();
            Integer visitId = f[5] == null ? null : ((Number) f[5]).intValue();
            String local = String.valueOf(f[6]);
            String visit = String.valueOf(f[7]);
            String texto = detalle(local, visit, fecha, hora, lugar);

            if (localId != null) {
                agregar(porToken, localId, id, (nuevo ? "⚽ Nuevo partido de " : "🔄 Partido reprogramado de ") + local, texto);
            }
            if (visitId != null) {
                agregar(porToken, visitId, id, (nuevo ? "⚽ Nuevo partido de " : "🔄 Partido reprogramado de ") + visit, texto);
            }
        }

        int enviados = 0;
        for (Map.Entry<String, List<Aviso>> e : porToken.entrySet()) {
            String token = e.getKey();
            List<Aviso> lista = e.getValue();
            List<Aviso> aEnviar = lista.size() > 3
                    ? List.of(new Aviso(0, "⚽ Tienes " + lista.size() + " partidos nuevos o cambiados",
                            "Abre Ligax7 para ver el calendario de tu equipo."))
                    : lista;
            for (Aviso a : aEnviar) {
                FcmService.Resultado r = fcm.enviar(token, Map.of(
                        "tipo", "partido",
                        "titulo", a.titulo(),
                        "texto", a.texto(),
                        "partidoId", String.valueOf(a.partidoId())));
                if (r == FcmService.Resultado.OK) enviados++;
                if (r == FcmService.Resultado.TOKEN_INVALIDO) {
                    em.createNativeQuery("DELETE FROM dispositivos WHERE token = ?1")
                            .setParameter(1, token).executeUpdate();
                    break;
                }
            }
        }

        // se marca como avisado aunque no hubiera celulares: quien se registre después no recibe avisos viejos
        for (Map.Entry<Integer, String> g : porGuardar.entrySet()) {
            guardarFirma(g.getKey(), g.getValue());
        }
        if (!inicializado) guardarFirma(0, "init");

        int avisosNuevos = revisarAvisos();
        enviados += avisosNuevos >= 0 ? avisosNuevos : 0;

        return new Resumen(cambiados, enviados, inicializado ? "ok" : "primera revisión: solo se registró lo existente");
    }

    /**
     * Avisos del admin (tabla avisos) que aún no se notificaron: push a todos los celulares con sesión.
     * Devuelve cuántos push se enviaron. La primera vez solo registra los avisos que ya existen.
     */
    @SuppressWarnings("unchecked")
    private int revisarAvisos() {
        List<Object> ya = em.createNativeQuery("SELECT aviso_id FROM aviso_notificado").getResultList();
        java.util.Set<Integer> conocidos = new java.util.HashSet<>();
        for (Object o : ya) conocidos.add(((Number) o).intValue());
        boolean inicializado = conocidos.contains(0);

        List<Object[]> avisos = em.createNativeQuery(
                "SELECT id_aviso, COALESCE(titulo, ''), COALESCE(descripcion, '') FROM avisos "
                        + "ORDER BY id_aviso DESC LIMIT 50").getResultList();

        List<Object[]> nuevos = new ArrayList<>();
        for (Object[] f : avisos) {
            if (!conocidos.contains(((Number) f[0]).intValue())) nuevos.add(f);
        }

        int enviados = 0;
        if (inicializado && !nuevos.isEmpty()) {
            List<Object> tokens = em.createNativeQuery(
                    "SELECT DISTINCT d.token FROM dispositivos d "
                            + "JOIN usuarios u ON u.id_usuario = d.id_usuario WHERE u.activo = TRUE").getResultList();
            // máximo 3 avisos por celular de una sola vez (los más recientes)
            List<Object[]> aEnviar = nuevos.size() > 3 ? nuevos.subList(0, 3) : nuevos;
            for (Object t : tokens) {
                String token = String.valueOf(t);
                for (Object[] f : aEnviar) {
                    String texto = String.valueOf(f[2]);
                    if (texto.length() > 300) texto = texto.substring(0, 297) + "...";
                    FcmService.Resultado r = fcm.enviar(token, Map.of(
                            "tipo", "aviso",
                            "titulo", "📢 " + f[1],
                            "texto", texto,
                            "avisoId", String.valueOf(((Number) f[0]).intValue())));
                    if (r == FcmService.Resultado.OK) enviados++;
                    if (r == FcmService.Resultado.TOKEN_INVALIDO) {
                        em.createNativeQuery("DELETE FROM dispositivos WHERE token = ?1")
                                .setParameter(1, token).executeUpdate();
                        break;
                    }
                }
            }
        }
        for (Object[] f : nuevos) guardarAviso(((Number) f[0]).intValue());
        if (!inicializado) guardarAviso(0);
        return enviados;
    }

    private void guardarAviso(int avisoId) {
        em.createNativeQuery("INSERT INTO aviso_notificado (aviso_id, notificado) VALUES (?1, now()) "
                        + "ON CONFLICT (aviso_id) DO NOTHING")
                .setParameter(1, avisoId)
                .executeUpdate();
    }

    /** Push de prueba a todos los celulares de un usuario. */
    @Transactional
    @SuppressWarnings("unchecked")
    public int probar(int idUsuario) {
        if (!fcm.configurado()) return 0;
        List<Object> tokens = em.createNativeQuery("SELECT token FROM dispositivos WHERE id_usuario = ?1")
                .setParameter(1, idUsuario).getResultList();
        int ok = 0;
        for (Object t : tokens) {
            FcmService.Resultado r = fcm.enviar(String.valueOf(t), Map.of(
                    "tipo", "partido",
                    "titulo", "⚽ Ligax7: prueba de notificación",
                    "texto", "Si ves esto, las notificaciones funcionan aunque la app esté cerrada.",
                    "partidoId", "0"));
            if (r == FcmService.Resultado.OK) ok++;
            if (r == FcmService.Resultado.TOKEN_INVALIDO) {
                em.createNativeQuery("DELETE FROM dispositivos WHERE token = ?1")
                        .setParameter(1, String.valueOf(t)).executeUpdate();
            }
        }
        return ok;
    }

    @SuppressWarnings("unchecked")
    private void agregar(Map<String, List<Aviso>> porToken, int equipoId, int partidoId, String titulo, String texto) {
        List<Object> tokens = em.createNativeQuery(
                        "SELECT DISTINCT d.token FROM dispositivos d "
                                + "JOIN jugador_equipo je ON je.id_usuario = d.id_usuario "
                                + "JOIN usuarios u ON u.id_usuario = d.id_usuario "
                                + "WHERE je.equipo_id = ?1 AND u.activo = TRUE")
                .setParameter(1, equipoId).getResultList();
        for (Object t : tokens) {
            porToken.computeIfAbsent(String.valueOf(t), k -> new ArrayList<>())
                    .add(new Aviso(partidoId, titulo, texto));
        }
    }

    private void guardarFirma(int partidoId, String firma) {
        em.createNativeQuery("INSERT INTO partido_notificado (partido_id, firma, notificado) VALUES (?1, ?2, now()) "
                        + "ON CONFLICT (partido_id) DO UPDATE SET firma = EXCLUDED.firma, notificado = now()")
                .setParameter(1, partidoId)
                .setParameter(2, firma)
                .executeUpdate();
    }

    private static String detalle(String local, String visit, String fecha, String hora, String lugar) {
        String cuando = "";
        try {
            if (!fecha.isBlank()) cuando = LocalDate.parse(fecha).format(DIA);
        } catch (Exception ignorado) {
            cuando = fecha;
        }
        if (!hora.isBlank()) cuando = cuando.isBlank() ? hora : cuando + " · " + hora;
        StringBuilder sb = new StringBuilder(local + " vs " + visit);
        if (!cuando.isBlank()) sb.append('\n').append(cuando);
        if (!lugar.isBlank()) sb.append("\n📍 ").append(lugar);
        return sb.toString();
    }
}
