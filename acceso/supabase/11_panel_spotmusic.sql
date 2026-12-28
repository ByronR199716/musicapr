-- =====================================================================
-- 11 · En el panel, PremiumMusic pasa a llamarse SpotMusic (2026-12-27)
--
-- EJECUTAR EL DÍA QUE SE PUBLIQUE LA APP OFICIAL, y después de 10_codigo_unico.sql.
--
-- · Copia a PremiumMusic el enlace de descarga para PC que tiene SpotMusic (si no tiene uno).
-- · SpotMusic pasa a "SpotMusic PC (anterior)" y queda desactivado: no se borra, porque la app
--   de PC toma de ahí su aviso de nueva versión. Sus códigos siguen funcionando.
-- · PremiumMusic pasa a llamarse SpotMusic. Su id interno sigue siendo 'premiummusic'.
--
-- No borra ni cambia ningún código. Se puede ejecutar más de una vez.
-- =====================================================================
do $do$
begin
  if pg_get_functiondef('public.validate_access(text,text,text,text)'::regprocedure)
     not like '%not (r.service_id in (''premiummusic'', ''spotmusic'')%' then
    raise exception 'Primero ejecuta 10_codigo_unico.sql. No se cambió nada.';
  end if;
  if (select count(*) from public.services where id in ('premiummusic', 'spotmusic')) <> 2 then
    raise exception 'No encontré los dos servicios. No se cambió nada.';
  end if;

  update public.services p
     set pc_download_url = s.pc_download_url
    from public.services s
   where p.id = 'premiummusic' and s.id = 'spotmusic'
     and coalesce(p.pc_download_url, '') = '' and coalesce(s.pc_download_url, '') <> '';

  update public.services set name = 'SpotMusic PC (anterior)', active = false where id = 'spotmusic';
  update public.services set name = 'SpotMusic' where id = 'premiummusic';
end;
$do$;

-- Resultado: así quedaron los dos servicios.
select id, name as nombre, active as activo, pc_download_url as enlace_pc
  from public.services where id in ('premiummusic', 'spotmusic') order by id;
