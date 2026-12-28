-- =====================================================================
-- 11 · En el panel queda un solo SpotMusic (2026-12-28)
--
-- EJECUTAR CUANDO LAS APPS NUEVAS YA ESTÉN PUBLICADAS, y después de 10_codigo_unico.sql.
--
-- · Los códigos de la SpotMusic anterior pasan a PremiumMusic. Ninguno se borra ni cambia de
--   duración: siguen abriendo las apps nuevas y las anteriores.
-- · PremiumMusic se llama ahora SpotMusic, con los enlaces de Android y de Windows.
-- · El servicio SpotMusic anterior se elimina. Antes se guarda una copia en respaldo_spotmusic.
-- · La SpotMusic de PC anterior recibe el aviso de la nueva: pregunta por 'spotmusic' y se le
--   responde con la versión de Windows de este servicio.
-- · Publica el aviso de versión nueva en Android (129) y en Windows (210). No es obligatorio.
--
-- O se aplica todo o no se cambia nada. Se puede ejecutar más de una vez.
-- =====================================================================
do $do$
declare
  v_android constant integer := 129;
  v_pc      constant integer := 210;
  v_apk     constant text := 'https://github.com/ByronR199716/musicapr/releases/latest/download/PremiumMusic-universal-release.apk';
  v_msi     constant text := 'https://github.com/ByronR199716/musicapr/releases/download/pc/SpotMusic-Setup.msi';
begin
  if pg_get_functiondef('public.validate_access(text,text,text,text)'::regprocedure)
     not like '%not (r.service_id in (''premiummusic'', ''spotmusic'')%' then
    raise exception 'Primero ejecuta 10_codigo_unico.sql. No se cambió nada.';
  end if;
  if not exists (select 1 from public.services where id = 'premiummusic') then
    raise exception 'No encontré el servicio premiummusic. No se cambió nada.';
  end if;

  -- Copia de lo que se elimina: el servicio y qué códigos eran suyos.
  create table if not exists public.respaldo_spotmusic (
    guardado timestamptz not null default now(), tipo text not null, dato jsonb not null
  );
  alter table public.respaldo_spotmusic enable row level security;
  revoke all on public.respaldo_spotmusic from anon, authenticated;
  insert into public.respaldo_spotmusic (tipo, dato)
    select 'servicio', to_jsonb(s) from public.services s where s.id = 'spotmusic'
    union all select 'version', to_jsonb(r) from public.app_releases r where r.service_id = 'spotmusic'
    union all select 'prueba', to_jsonb(t) from public.trial_devices t where t.service_id = 'spotmusic'
    union all select 'codigo', jsonb_build_object('id', c.id, 'code', c.code) from public.access_codes c where c.service_id = 'spotmusic';

  update public.access_codes set service_id = 'premiummusic' where service_id = 'spotmusic';
  -- Quien ya usó su prueba gratis en la anterior sigue contando como que la usó.
  insert into public.trial_devices (service_id, device_id, code_id, used_at)
    select 'premiummusic', device_id, code_id, used_at from public.trial_devices where service_id = 'spotmusic'
    on conflict (service_id, device_id) do nothing;
  if to_regclass('public.manuals') is not null then
    execute 'update public.manuals set service_id = ''premiummusic'' where service_id = ''spotmusic''';
  end if;
  delete from public.services where id = 'spotmusic';

  update public.services
     set name = 'SpotMusic', active = true, pc_download_url = v_msi,
         download_url = coalesce(nullif(download_url, ''), v_apk)
   where id = 'premiummusic';

  insert into public.app_releases (service_id, platform, version_code, download_url, notes, github_repo) values
    ('premiummusic', 'android', v_android, v_apk, 'PremiumMusic ahora se llama SpotMusic, con ícono nuevo y muchas mejoras.', 'ByronR199716/musicapr'),
    ('premiummusic', 'pc', v_pc, v_msi, 'SpotMusic totalmente renovada. Si vienes de la versión anterior, tus listas guardadas solo en esa app no pasan a la nueva.', 'ByronR199716/musicapr')
  on conflict (service_id, platform) do update
    set version_code = greatest(public.app_releases.version_code, excluded.version_code),
        download_url = excluded.download_url, notes = excluded.notes,
        github_repo = excluded.github_repo, updated_at = now();
end;
$do$;

-- La SpotMusic de PC anterior pregunta por 'spotmusic' / 'pc'.
create or replace function public.get_app_update(p_service text, p_platform text default 'android')
returns jsonb
language sql stable security definer set search_path = ''
as $$
  select coalesce(
    (select jsonb_build_object(
              'version_code', r.version_code,
              'min_version_code', r.min_version_code,
              'url', r.download_url,
              'notes', coalesce(r.notes, ''))
       from public.app_releases r
      where r.service_id = case when p_service = 'spotmusic' and p_platform = 'pc' then 'premiummusic' else p_service end
        and r.platform = p_platform
        and r.version_code > 0
        and coalesce(r.download_url, '') <> ''),
    '{}'::jsonb);
$$;

-- Resultado: un solo SpotMusic, con sus dos versiones publicadas.
select s.name as servicio, r.platform as app, r.version_code as version, r.download_url as enlace,
       (select count(*) from public.access_codes c where c.service_id = s.id) as codigos
  from public.services s join public.app_releases r on r.service_id = s.id
 where s.id in ('premiummusic', 'spotmusic') order by r.platform;
