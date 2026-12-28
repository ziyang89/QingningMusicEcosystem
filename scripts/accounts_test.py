import subprocess, time, json, urllib.request, urllib.error, os, shutil, sys
ROOT=os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)
EXE=os.path.join(ROOT,'server','target','release','qingning-music.exe' if os.name=='nt' else 'qingning-music')
os.makedirs('.hallmark', exist_ok=True)
dd='.hallmark/acctdata'
if os.path.isdir(dd): shutil.rmtree(dd)
port=58312; base=f'http://127.0.0.1:{port}'
env=dict(os.environ, QN_BIND=f'127.0.0.1:{port}', QN_DATA_DIR=dd, QN_MUSIC_DIRS='testdata/music', QN_ADMIN_PASSWORD='test1234', QN_SCAN_ON_START='true')
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from _testkit import Checker, http_json
_C=Checker()
chk=_C.check
def call(method, path, token=None, body=None):
    st, _, j = http_json(base, method, path, token=token, body=body, timeout=30)
    return st, j
log=open('.hallmark/acct-server.log','w')
p=subprocess.Popen([EXE], env=env, stdout=log, stderr=subprocess.STDOUT)
try:
    for _ in range(60):
        try: call('GET','/api/v1/health'); break
        except Exception: time.sleep(0.2)
    _, j=call('POST','/api/v1/auth/login', body={'username':'admin','password':'test1234'}); adm=j['data']['token']
    chk('login user has displayName/avatar', j['data']['user'].get('displayName')=='admin' and 'avatar' in j['data']['user'], str(j['data']['user']))
    # wait scan
    for _ in range(80):
        _, s=call('GET','/api/v1/library/status', adm)
        if s['data']['state']!='scanning': break
        time.sleep(0.2)
    _, tr=call('GET','/api/v1/tracks?size=20', adm); tracks=tr['data']['list']; t1, t2 = tracks[0]['id'], tracks[1]['id']
    # admin creates bob
    st, j=call('POST','/api/v1/users', adm, {'username':'bob','password':'bob12345','displayName':'小鲍'})
    chk('admin create user', st==200 and j['data']['user']['username']=='bob' and j['data']['user']['displayName']=='小鲍' and j['data']['user']['isAdmin']==False, str(j)[:200])
    bob_id=j['data']['user']['id']
    st, j=call('POST','/api/v1/users', adm, {'username':'bob','password':'bob12345'}); chk('duplicate username rejected', st==400, f'{st} {j}')
    st, j=call('POST','/api/v1/users', adm, {'username':'x','password':'bob12345'}); chk('short username rejected', st==400, f'{st} {j}')
    st, j=call('POST','/api/v1/users', adm, {'username':'carl','password':'123'}); chk('short password rejected', st==400, f'{st} {j}')
    st, j=call('POST','/api/v1/users', adm, {'username':'bad name','password':'123456'}); chk('space in username rejected', st==400, f'{st} {j}')
    # bob login
    _, j=call('POST','/api/v1/auth/login', body={'username':'bob','password':'bob12345'}); bob=j['data']['token']
    chk('bob login', bool(bob))
    st, j=call('POST','/api/v1/users', bob, {'username':'eve','password':'eve12345'}); chk('non-admin cannot create user (403)', st==403, f'{st} {j}')
    st, j=call('GET','/api/v1/users', bob); chk('non-admin cannot list users (403)', st==403, f'{st} {j}')
    st, j=call('DELETE', f'/api/v1/users/{bob_id}', bob); chk('non-admin cannot delete user (403)', st==403, f'{st} {j}')
    # profile
    av='data:image/png;base64,'+('A'*120)
    st, j=call('POST','/api/v1/me/profile', bob, {'displayName':'鲍勃','avatar':av})
    chk('bob updates own profile', st==200 and j['data']['user']['displayName']=='鲍勃' and j['data']['user']['avatar']==av, str(j)[:160])
    st, j=call('POST','/api/v1/me/profile', bob, {'displayName':'x'*40}); chk('long displayName rejected', st==400, f'{st}')
    st, j=call('POST','/api/v1/me/profile', bob, {'avatar':'data:text/html;base64,AAAA'}); chk('non-image avatar rejected', st==400, f'{st}')
    # favorites / history isolation
    call('POST', f'/api/v1/favorites/{t1}', adm); call('POST', f'/api/v1/favorites/{t2}', bob)
    _, fa=call('GET','/api/v1/favorites', adm); _, fb=call('GET','/api/v1/favorites', bob)
    chk('favorites isolated per account', [x['id'] for x in fa['data']['list']]==[t1] and [x['id'] for x in fb['data']['list']]==[t2], f"{fa['data']['list']} | {fb['data']['list']}")
    call('POST', f'/api/v1/history/{t2}', adm); call('POST', f'/api/v1/history/{t1}', bob)
    _, ha=call('GET','/api/v1/history', adm); _, hb=call('GET','/api/v1/history', bob)
    chk('history isolated per account', [x['id'] for x in ha['data']['list']]==[t2] and [x['id'] for x in hb['data']['list']]==[t1], f"{[x['id'] for x in ha['data']['list']]} | {[x['id'] for x in hb['data']['list']]}")
    _, ta=call('GET','/api/v1/tracks?size=20', bob); chk('library shared (same track count)', ta['data']['total']==tr['data']['total'], f"{ta['data']['total']} vs {tr['data']['total']}")
    # users list shows counts
    _, ul=call('GET','/api/v1/users', adm); ub=[u for u in ul['data']['users'] if u['id']==bob_id][0]
    chk('users list counts/profile', ub['favoriteCount']==1 and ub['playCount']==1 and ub['displayName']=='鲍勃' and ub['avatar'].startswith('data:image/png'), str(ub)[:160])
    # role change
    st, j=call('POST', f'/api/v1/users/{bob_id}/role', adm, {'isAdmin':True}); chk('promote bob', st==200 and j['data']['user']['isAdmin']==True, f'{st} {j}')
    st, j=call('POST','/api/v1/users', bob, {'username':'eve','password':'eve12345'}); chk('promoted bob can create user', st==200, f'{st} {j}')
    st, j=call('POST', f'/api/v1/users/{bob_id}/role', bob, {'isAdmin':False}); chk('cannot change own role', st==400, f'{st} {j}')
    st, j=call('POST', f'/api/v1/users/{bob_id}/role', adm, {'isAdmin':False}); chk('demote bob', st==200 and j['data']['user']['isAdmin']==False, f'{st}')
    # ---- 最高权限管理员（is_owner = 最早创建的账号）与其他管理员的层级 ----
    _, me=call('GET','/api/v1/me', adm); chk('initial admin is owner (最高权限管理员)', me['data']['user'].get('isOwner') == True, str(me['data']['user']))
    admin_id = me['data']['user']['id']
    _, ul=call('GET','/api/v1/users', adm); owner_rows=[u for u in ul['data']['users'] if u['isOwner']]
    chk('exactly one owner, listed first', len(owner_rows)==1 and ul['data']['users'][0]['id']==admin_id and owner_rows[0]['username']=='admin', str([(u['username'],u['isOwner']) for u in ul['data']['users']]))
    # 最高权限管理员新增一个后设置的管理员 carl
    st, j=call('POST','/api/v1/users', adm, {'username':'carl','password':'carl12345','displayName':'卡尔','isAdmin':True})
    chk('owner creates later admin', st==200 and j['data']['user']['isAdmin']==True and j['data']['user']['isOwner']==False, f'{st} {j}')
    carl_id=j['data']['user']['id']
    _, j=call('POST','/api/v1/auth/login', body={'username':'carl','password':'carl12345'}); carl=j['data']['token']; chk('carl login', bool(carl))
    # 后设置的管理员：不能更改/删除最高权限管理员
    st, j=call('POST', f'/api/v1/users/{admin_id}/password', carl, {'password':'hacked123'}); chk('later admin cannot reset owner password', st in (400,403), f'{st} {j}')
    st, j=call('POST', f'/api/v1/users/{admin_id}/role', carl, {'isAdmin':False}); chk('later admin cannot change owner role', st in (400,403), f'{st} {j}')
    st, j=call('DELETE', f'/api/v1/users/{admin_id}', carl); chk('later admin cannot delete/注销 owner', st in (400,403), f'{st} {j}')
    # 后设置的管理员：不能新增管理员、不能改/删其他管理员（bob）
    st, j=call('POST', f'/api/v1/users/{bob_id}/role', adm, {'isAdmin':True}); chk('owner re-promotes bob (for admin-vs-admin checks)', st==200, f'{st} {j}')
    st, j=call('POST','/api/v1/users', carl, {'username':'frank','password':'frank12345','isAdmin':True}); chk('later admin cannot create admin account (403)', st==403, f'{st} {j}')
    st, j=call('POST', f'/api/v1/users/{bob_id}/role', carl, {'isAdmin':True}); chk('later admin cannot change another admin role (403)', st==403, f'{st} {j}')
    st, j=call('POST', f'/api/v1/users/{bob_id}/password', carl, {'password':'whatever12'}); chk('later admin cannot reset another admin password (403)', st==403, f'{st} {j}')
    st, j=call('DELETE', f'/api/v1/users/{bob_id}', carl); chk('later admin cannot delete another admin (403)', st==403, f'{st} {j}')
    # 后设置的管理员：可以管理普通用户（新增 / 重置密码 / 删除）
    st, j=call('POST','/api/v1/users', carl, {'username':'dave','password':'dave12345'}); chk('later admin creates normal user', st==200 and j['data']['user']['isAdmin']==False, f'{st} {j}')
    dave_id=j['data']['user']['id']
    st, j=call('POST', f'/api/v1/users/{dave_id}/role', carl, {'isAdmin':True}); chk('later admin cannot promote normal user (403)', st==403, f'{st} {j}')
    st, j=call('POST', f'/api/v1/users/{dave_id}/password', carl, {'password':'dave99999'}); chk('later admin resets normal user password', st==200, f'{st} {j}')
    st, j=call('DELETE', f'/api/v1/users/{dave_id}', carl); chk('later admin deletes normal user', st==200, f'{st} {j}')
    # 最高权限管理员可以管理后设置的管理员（重置密码 / 取消管理员 / 删除）
    st, j=call('POST', f'/api/v1/users/{carl_id}/password', adm, {'password':'carlnew99'}); chk('owner resets later admin password', st==200, f'{st} {j}')
    st, j=call('GET','/api/v1/me', carl); chk('carl old session revoked', st==401, f'{st}')
    _, j=call('POST','/api/v1/auth/login', body={'username':'carl','password':'carlnew99'}); carl=j['data']['token']
    st, j=call('POST', f'/api/v1/users/{carl_id}/role', adm, {'isAdmin':False}); chk('owner demotes later admin', st==200 and j['data']['user']['isAdmin']==False, f'{st} {j}')
    st, j=call('POST', f'/api/v1/users/{carl_id}/role', adm, {'isAdmin':True}); chk('owner re-promotes carl', st==200, f'{st}')
    st, j=call('DELETE', f'/api/v1/users/{carl_id}', adm); chk('owner deletes later admin', st==200, f'{st} {j}')
    # 最高权限管理员自己也不能注销/降级
    st, j=call('DELETE', f'/api/v1/users/{admin_id}', adm); chk('owner cannot delete/注销 self', st==400, f'{st} {j}')
    st, j=call('POST', f'/api/v1/users/{admin_id}/role', adm, {'isAdmin':False}); chk('owner cannot demote self', st==400, f'{st} {j}')
    _, j=call('GET','/api/v1/me', adm); chk('owner still owner after attempts', j['data']['user'].get('isOwner') == True and j['data']['user'].get('isAdmin') == True)

    # reset password revokes sessions
    st, j=call('POST', f'/api/v1/users/{bob_id}/password', adm, {'password':'newpass99'}); chk('admin resets bob password', st==200, f'{st} {j}')
    st, j=call('GET','/api/v1/me', bob); chk('bob old session revoked after reset (401)', st==401, f'{st}')
    st, j=call('POST','/api/v1/auth/login', body={'username':'bob','password':'newpass99'}); chk('bob login with new password', st==200, f'{st}'); bob=j['data']['token']
    # ---- 账号流转到小爱音箱开关（默认允许；管理员可关；关闭后流转接口 403）----
    _, j=call('POST','/api/v1/auth/login', body={'username':'bob','password':'newpass99'}); chk('bob login user has castEnabled', j['data']['user'].get('castEnabled') == True, str(j['data']['user']))
    _, j=call('GET','/api/v1/me', bob); chk('me has castEnabled', j['data']['user'].get('castEnabled') == True, str(j['data']['user']))
    _, j=call('GET','/api/v1/cast/status', bob); chk('cast status castAllowed defaults true', j['data'].get('castAllowed') == True, str(j['data'])[:160])
    _, ul=call('GET','/api/v1/users', adm); chk('users list has castEnabled', all('castEnabled' in u for u in ul['data']['users']), str(ul['data']['users'][0])[:160])
    st, j=call('POST','/api/v1/users', adm, {'username':'nina','password':'nina12345'}); nina_id=j['data']['user']['id']
    _, j=call('POST','/api/v1/auth/login', body={'username':'nina','password':'nina12345'}); nina=j['data']['token']
    st, j=call('POST', f'/api/v1/users/{bob_id}/cast', nina, {'enabled':False}); chk('non-admin cannot toggle cast permission (403)', st==403, f'{st} {j}')
    st, j=call('DELETE', f'/api/v1/users/{nina_id}', adm); chk('cleanup nina', st==200, f'{st} {j}')
    st, j=call('POST', f'/api/v1/users/{bob_id}/cast', bob, {'enabled':False}); chk('admin cannot change own cast permission (400)', st==400, f'{st} {j}')
    st, j=call('POST', f'/api/v1/users/{admin_id}/cast', adm, {'enabled':False}); chk('owner cast permission cannot be changed (400)', st==400, f'{st} {j}')
    st, j=call('POST', f'/api/v1/users/{bob_id}/cast', adm, {'enabled':False})
    chk('owner disables bob cast', st==200 and j['data']['user'].get('castEnabled') == False and j['data'].get('castStopped') == False, f'{st} {j}')
    _, j=call('GET','/api/v1/cast/status', bob); chk('disabled bob status castAllowed false', j['data'].get('castAllowed') == False, str(j['data'])[:160])
    st, j=call('POST','/api/v1/cast/play', bob, {'trackId':t1}); chk('disabled bob cast play 403', st==403 and '小爱流转' in j.get('msg',''), f'{st} {j}')
    st, j=call('POST','/api/v1/cast/pause', bob, {}); chk('disabled bob cast pause 403', st==403, f'{st} {j}')
    st, j=call('POST','/api/v1/cast/resume', bob, {}); chk('disabled bob cast resume 403', st==403, f'{st} {j}')
    st, j=call('POST','/api/v1/cast/stop', bob, {}); chk('disabled bob cast stop 403', st==403, f'{st} {j}')
    st, j=call('POST','/api/v1/cast/volume', bob, {'volume':30}); chk('disabled bob cast volume 403', st==403, f'{st} {j}')
    st, j=call('GET','/api/v1/cast/live', bob); chk('disabled bob cast live 403', st==403, f'{st} {j}')
    st, j=call('POST', f'/api/v1/users/{bob_id}/cast', adm, {'enabled':True})
    chk('owner re-enables bob cast', st==200 and j['data']['user'].get('castEnabled') == True, f'{st} {j}')
    _, j=call('GET','/api/v1/cast/status', bob); chk('re-enabled bob status castAllowed true', j['data'].get('castAllowed') == True, str(j['data'])[:160])
    # admin cannot delete self
    _, me=call('GET','/api/v1/me', adm); admin_id=me['data']['user']['id']
    st, j=call('DELETE', f'/api/v1/users/{admin_id}', adm); chk('admin cannot delete self', st==400, f'{st}')
    st, j=call('POST', f'/api/v1/users/{admin_id}/role', adm, {'isAdmin':False}); chk('admin cannot change own role', st==400, f'{st}')
    # delete bob
    st, j=call('DELETE', f'/api/v1/users/{bob_id}', adm); chk('admin deletes bob', st==200, f'{st} {j}')
    st, j=call('GET','/api/v1/me', bob); chk('deleted bob session invalid', st==401, f'{st}')
    st, j=call('POST','/api/v1/auth/login', body={'username':'bob','password':'newpass99'}); chk('deleted bob cannot login', st==401, f'{st}')
    print(f'结果：PASS {_C.ok} / FAIL {_C.bad}')
    if _C.bad: sys.exit(1)
finally:
    p.terminate()
    try: p.wait(timeout=5)
    except Exception: p.kill()
    log.close()
