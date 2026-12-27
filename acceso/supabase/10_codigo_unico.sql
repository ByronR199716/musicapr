-- =====================================================================
-- 10 · Un mismo código para SpotMusic en celular y PC (2026-12-27)
--
-- La app del celular valida con el servicio 'premiummusic' y la de PC con
-- 'spotmusic'. Con esto, un código de cualquiera de los dos sirve en las dos.
-- Los demás servicios siguen igual: cada código solo abre el suyo.
--
-- · El celular y la PC cuentan juntos para el límite de dispositivos del código.
-- · La regla de "una prueba por dispositivo" también los cuenta como una sola app.
-- · No cambia ni borra ningún código, y las apps instaladas no se tocan.
--
-- Cambia solo dos condiciones de la función que ya está en uso; si no las
-- encuentra tal cual, se detiene sin cambiar nada. Se puede ejecutar más de una vez.
-- =====================================================================
do $do$
declare
  v_def   text := pg_get_functiondef('public.validate_access(text,text,text,text)'::regprocedure);
  v_old1  text := 'r.service_id <> v_service';
  v_new1  text := '(r.service_id <> v_service and not (r.service_id in (''premiummusic'', ''spotmusic'') and v_service in (''premiummusic'', ''spotmusic'')))';
  v_old2  text := 't.service_id = r.service_id';
  v_new2  text := '(t.service_id = r.service_id or (t.service_id in (''premiummusic'', ''spotmusic'') and r.service_id in (''premiummusic'', ''spotmusic'')))';
begin
  if position(v_new1 in v_def) > 0 and position(v_new2 in v_def) > 0 then
    raise notice 'El código único ya estaba activado.';
    return;
  end if;
  if (length(v_def) - length(replace(v_def, v_old1, ''))) / length(v_old1) <> 1
     or (length(v_def) - length(replace(v_def, v_old2, ''))) / length(v_old2) <> 1 then
    raise exception 'La función validate_access no es la esperada: no se cambió nada. Avísame antes de seguir.';
  end if;
  execute replace(replace(v_def, v_old1, v_new1), v_old2, v_new2);
end;
$do$;

-- Resultado: debe decir "Listo".
select case
         when pg_get_functiondef('public.validate_access(text,text,text,text)'::regprocedure)
              like '%not (r.service_id in (''premiummusic'', ''spotmusic'')%'
         then 'Listo: un mismo código sirve en celular y PC'
         else 'No se aplicó'
       end as resultado;
