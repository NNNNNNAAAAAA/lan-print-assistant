"""Verify the dedicated five-photo probe output on both pages."""
import pypdfium2 as pdfium
from check_formats import assert_emulator
from check_office import app, out, run

def verify(raw):
    doc=pdfium.PdfDocument(raw)
    assert len(doc)==2
    for page,expected in enumerate([[(255,0,0),(0,255,0),(0,0,255),(255,255,0)],
                                     [(255,0,255),(255,255,255),(255,255,255),(255,255,255)]]):
        image=doc[page].render(scale=1).to_pil().convert("RGB")
        image.save(out/("qa-collage-"+str(page)+".png"))
        for pos,color in enumerate(expected):
            x,y=[150,445][pos%2],[210,632][pos//2]
            actual=image.getpixel((x,y))
            assert all(abs(a-b)<10 for a,b in zip(actual,color)),(pos,actual,color)
    doc.close()

if __name__=="__main__":
    assert_emulator()
    verify(run("exec-out","run-as",app,"cat","cache/protocol-qa/collage.pdf",binary=True))
    print("PASS five images, original order, four per page, empty cells")
