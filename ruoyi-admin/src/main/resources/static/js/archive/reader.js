$(function() {
    var options=readerOptions, page=1, zoom=1, rotation=0, image=$('#reader-image'), requestId=0, objectUrl;
    var prefix=ctx+'records/reading/'+options.archiveId+'/file/'+options.fileId+'/version/'+options.version;
    function address(n) { return prefix+'/page/'+n+'?action='+options.action; }
    function updateTransform() {
        var width=Math.min(1100, Math.max(320, window.innerWidth-70));
        image.css({width:width*zoom+'px',transform:'rotate('+rotation+'deg)',marginTop: rotation%180 ? width*zoom/4+'px' : '0'});
        $('#zoom-label').text(Math.round(zoom*100)+'%');
    }
    function load() {
        var id=++requestId;
        $('#reader-error').text(''); image.hide();
        fetch(address(page),{credentials:'same-origin',cache:'no-store'}).then(function(response) {
            if (!response.ok || !(response.headers.get('Content-Type')||'').includes('image/png')) throw new Error('预览失败，权限或文件状态可能已变化，请重新打开附件。');
            return response.blob();
        }).then(function(blob) {
            if(id!==requestId) return;
            if(objectUrl) URL.revokeObjectURL(objectUrl);
            objectUrl=URL.createObjectURL(blob); image.attr('src',objectUrl).show(); updateTransform();
            $('#page-number').val(page); $('#previous-page').prop('disabled',page<=1); $('#next-page').prop('disabled',page>=options.pages);
        }).catch(function(error) { if(id===requestId) $('#reader-error').text(error.message); });
    }
    if(options.action==='print') {
        var n=1;
        function next() {
            if(n>options.pages) { $('#print-document').prop('disabled',false).text('打印'); window.print(); return; }
            var element=$('<img class="print-page" alt="打印页面">');
            element.on('load',function(){n++;next();}).on('error',function(){ $('#reader-error').text('页面加载失败，请刷新后重试'); });
            element.attr('src',address(n)).appendTo('#reader-stage');
        }
        $('#print-document').on('click',function(){window.print();}); next(); return;
    }
    $('#previous-page').on('click',function(){if(page>1){page--;load();}});
    $('#next-page').on('click',function(){if(page<options.pages){page++;load();}});
    $('#page-number').on('change',function(){var n=Number(this.value);if(Number.isInteger(n)&&n>=1&&n<=options.pages){page=n;load();}else $(this).val(page);});
    $('#zoom-in').on('click',function(){zoom=Math.min(3,zoom+0.25);updateTransform();});
    $('#zoom-out').on('click',function(){zoom=Math.max(0.25,zoom-0.25);updateTransform();});
    $('#rotate').on('click',function(){rotation=(rotation+90)%360;updateTransform();});
    $('#fullscreen').on('click',function(){if(document.fullscreenElement) document.exitFullscreen(); else document.documentElement.requestFullscreen();});
    $(window).on('resize',updateTransform).on('beforeunload',function(){if(objectUrl)URL.revokeObjectURL(objectUrl);}); load();
});
