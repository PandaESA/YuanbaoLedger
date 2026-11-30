"""Index original Android screenshots; requires Python and Pillow, no network access."""
import argparse
import csv
import hashlib
import html
import io
import json
from pathlib import Path
import shutil
import zipfile
from PIL import Image, ImageDraw, ImageOps


def export(repo: Path, sources: dict, validation: dict) -> None:
    assert validation['main']['failures'] == 0 and validation['main']['errors'] == 0
    docs = repo / 'docs' / 'visual-acceptance'
    reports = repo / 'app' / 'build' / 'reports' / 'visual-acceptance'
    docs.mkdir(parents=True, exist_ok=True)
    reports.mkdir(parents=True, exist_ok=True)
    rows, sections, index = [], [], ['# 实际截图索引', '', '2026-11-14；原始 PNG 未经修改。缩略联系表仅用于浏览，关键截图另保留原尺寸。全部 PNG 和可浏览 HTML 位于本机 `app/build/reports/visual-acceptance/pages.zip`。', '']
    keys = {
        'normal': {'12b-blue-record.png', 'startup-settled.png'},
        'small': {'17-month-picker.png', '33-memo.png', 's06-account-long-name.png', 's16-report-full-amount.png'},
        'landscape': {'32-record-input.png', '33-memo.png', 'startup-settled.png'},
    }
    with zipfile.ZipFile(reports / 'pages.zip', 'w', compression=zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        for profile, directories in sources.items():
            captures = {}
            for directory in directories:
                path = Path(directory)
                assert path.is_dir(), path
                for png in sorted(path.glob('*.png')):
                    assert '(' not in png.name, 'Use a unique capture label: ' + str(png)
                    captures[png.name] = png
            assert len(captures) == 79, (profile, len(captures))
            ordered = sorted(captures.items())
            landscape = profile == 'landscape'
            cols, per_page = (2, 8) if landscape else (3, 9)
            cell_w, cell_h = (640, 385) if landscape else (340, 750)
            thumb = (630, 355) if landscape else (324, 720)
            index += ['## ' + profile, '', '79 张原始截图，包括两个开屏阶段。', '']
            sheet_links = []
            for offset in range(0, len(ordered), per_page):
                subset = ordered[offset:offset + per_page]
                sheet = Image.new('RGB', (cols * cell_w, ((len(subset) + cols - 1) // cols) * cell_h), '#dddddd')
                for position, (name, path) in enumerate(subset):
                    with Image.open(path) as source:
                        sheet.paste(ImageOps.contain(source.convert('RGB'), thumb), ((position % cols) * cell_w + 5, (position // cols) * cell_h + 25))
                    ImageDraw.Draw(sheet).text(((position % cols) * cell_w + 5, (position // cols) * cell_h + 5), Path(name).stem, fill='black')
                filename = f'{profile}-{offset // per_page + 1:02}.jpg'
                sheet.save(docs / filename, quality=90, optimize=True)
                sheet_links.append(f'[{offset // per_page + 1:02}]({filename})')
            index += ['联系表：' + ' · '.join(sheet_links), '', '原尺寸重点截图：', '']
            cards = []
            for name, path in ordered:
                data = path.read_bytes()
                with Image.open(path) as picture:
                    width, height = picture.size
                rows.append([profile, name, path.parent.name.removeprefix('ledger-visual-'), width, height, hashlib.sha256(data).hexdigest()])
                archive.writestr(profile + '/' + name, data)
                cards.append(f'<a href="{profile}/{html.escape(name)}"><img loading="lazy" src="{profile}/{html.escape(name)}" alt="{html.escape(name)}"><span>{html.escape(name)}</span></a>')
                if name in keys[profile]:
                    filename = profile + '-' + name
                    shutil.copyfile(path, docs / filename)
                    index.append(f'- [{name}]({filename})')
            index.append('')
            sections.append(f'<h2 id="{profile}">{profile}</h2><div class="grid">' + ''.join(cards) + '</div>')
        csv_buffer = io.StringIO(newline='')
        writer = csv.writer(csv_buffer, lineterminator='\n')
        writer.writerow(['profile', 'filename', 'capture_set', 'width', 'height', 'sha256'])
        writer.writerows(rows)
        csv_data = csv_buffer.getvalue()
        archive.writestr('capture-index.csv', csv_data)
        page = '<!doctype html><html lang="zh-CN"><meta charset="utf-8"><title>AndroidLedger 页面视觉验收</title><style>body{font-family:system-ui;margin:24px;background:#f4f4f6;color:#222}nav a{margin-right:20px}.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(210px,1fr));gap:16px}.grid a{display:flex;flex-direction:column;background:white;padding:10px;word-break:break-word;color:#222}.grid img{width:100%;height:350px;object-fit:contain}span{font-size:13px;margin-top:8px}</style><h1>AndroidLedger 页面视觉验收</h1><p>2026-11-14；点击图片查看原尺寸，全部 PNG 保持原始像素。</p><nav><a href="#normal">常规</a><a href="#small">小屏大字体</a><a href="#landscape">横屏</a></nav>' + ''.join(sections) + '</html>'
        archive.writestr('index.html', page)
    (docs / 'capture-index.csv').write_bytes(csv_data.encode('utf-8'))
    (docs / 'validation.json').write_text(json.dumps(validation, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    (docs / 'index.md').write_text('\n'.join(index), encoding='utf-8')
    print(json.dumps({'captures': len(rows), 'contact_sheets': len(list(docs.glob('*.jpg'))), 'zip_bytes': (reports / 'pages.zip').stat().st_size}, ensure_ascii=False))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sources', type=Path, required=True, help='JSON mapping profile to capture directories, later directories replace earlier same-named frames')
    parser.add_argument('--validation', type=Path, required=True, help='JSON containing actual successful test results')
    args = parser.parse_args()
    export(Path(__file__).resolve().parents[1], json.loads(args.sources.read_text(encoding='utf-8')), json.loads(args.validation.read_text(encoding='utf-8')))
