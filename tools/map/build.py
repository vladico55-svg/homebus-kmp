"""Собирает стиль карты (светлый и тёмный) из стиля homebus-data.
Улицы и дома тихие, чтобы маршрут был самым ярким; магазины и значки убраны; подписи на иврите.
Запуск: python3 tools/map/build.py <homebus-data>/map/style-light.json"""
import json, sys, os
SRC = sys.argv[1]; OUT = os.path.join(os.path.dirname(__file__), '../../androidApp/src/main/assets/map')
L = dict(land='#EFEFEA', water='#BBD7EA', park='#CFE5C0', zone='#E6E6E0', building='#DDDDD6', road='#FFFFFF', case='#D6D6CF',
         major='#FBE7AE', major_case='#E3CB84', highway='#F7D58A', highway_case='#D9B863', path='#FFFFFF', rail='#A9AFB8',
         border='#A9AFB8', label='#4B5563', halo='#FFFFFF', town='#14213A')
D = dict(land='#1B2432', water='#16324A', park='#1F3A30', zone='#202A39', building='#28344A', road='#364357', case='#151C28',
         major='#5A5136', major_case='#151C28', highway='#6B5E38', highway_case='#151C28', path='#303C4F', rail='#66748A',
         border='#66748A', label='#C3CDDA', halo='#151C28', town='#F1F5FA')
DROP = ('address_label', 'roads_oneway', 'pois', 'roads_shields', 'landuse_runway', 'landuse_zoo', 'places_country', 'places_region')

def color(i):
    if i in ('background', 'earth'): return 'land'
    if i.startswith('landcover'): return None
    if 'water' in i: return 'water'
    if 'park' in i or 'green' in i: return 'park'
    if i == 'buildings': return 'building'
    if i.startswith('landuse'): return 'zone'
    if 'rail' in i: return 'rail'
    if 'boundar' in i: return 'border'
    case = '_case' if 'casing' in i else ''
    if 'highway' in i: return 'highway' + case
    if 'major' in i or 'link' in i: return 'major' + case
    if 'other' in i or 'pier' in i: return 'case' if case else 'path'
    return 'case' if case else 'road'

for name, P in (('light', L), ('dark', D)):
    s = json.load(open(SRC)); s['name'] = 'HomeBus ' + name
    s['glyphs'] = 'asset://map/glyphs/{fontstack}/{range}.pbf'; s.pop('sprite', None)
    out = []
    for l in s['layers']:
        i = l['id']
        if i in DROP or i == 'landcover': continue
        p = l.setdefault('paint', {})
        if l['type'] == 'symbol':
            lay = l['layout']
            for k in [k for k in lay if k.startswith('icon')]: del lay[k]
            for k in [k for k in p if k.startswith('icon')]: del p[k]
            lay['text-font'] = ['Rubik']
            lay['text-field'] = ['coalesce', ['get', 'name:he'], ['get', 'name']]
            lay.pop('text-transform', None); lay.pop('text-letter-spacing', None)
            if i.startswith('roads'):
                lay['text-size'] = ['interpolate', ['linear'], ['zoom'], 13, 12, 17, 16]; l['minzoom'] = max(l.get('minzoom', 0), 15 if 'minor' in i else 13)
            if i == 'places_subplace': lay['text-size'] = 14; l['minzoom'] = 12.5; l['maxzoom'] = 15.5
            p['text-color'] = P['town'] if i.startswith('places') else P['label']
            p['text-halo-color'] = P['halo']; p['text-halo-width'] = 1.6
        else:
            c = color(i)
            for k in ('background-color', 'fill-color', 'line-color'):
                if k in p or k.startswith(l['type']): 
                    if k.split('-')[0] == l['type']: p[k] = P[c]
            for k in [k for k in p if k.endswith('-pattern') or k == 'fill-outline-color']: del p[k]
            if i == 'buildings': p['fill-opacity'] = 1; l['minzoom'] = 14.5
        out.append(l)
    s['layers'] = out
    json.dump(s, open(os.path.join(OUT, name + '.json'), 'w'), ensure_ascii=False, separators=(',', ':'))
    print(name, len(out), 'слоёв')
