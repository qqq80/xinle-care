(function(){
  var K='yueji.v1', M='__MIRROR_JSON__';
  try{
    // 覆盖安装后若 WebView 存储意外丢失，用原生镜像兜底恢复
    var c=localStorage.getItem(K);
    if((!c||c==='null')&&M){ localStorage.setItem(K,M); c=M; }
    // 包装 setItem：页面每次 saveState() 都同步双写到原生镜像
    var _s=Storage.prototype.setItem;
    Storage.prototype.setItem=function(k,v){
      _s.apply(this,arguments);
      try{ if(k===K&&window.YuejiBridge) YuejiBridge.writeMirror(String(v)); }catch(e){}
    };
    // 启动时把当前 localStorage 再写一次镜像，确保两边一致
    if(c&&window.YuejiBridge){ try{ YuejiBridge.writeMirror(c); }catch(e){} }
  }catch(e){}
})();

// WebView 不处理 blob: 下载，导出备份时把内容交给原生写文件（浏览器里自动跳过）
(function(){
  if(!window.URL || typeof URL.createObjectURL !== 'function') return;
  var _create = URL.createObjectURL;
  URL.createObjectURL = function(blob){
    var u = _create.apply(this, arguments);
    try{
      if(blob && blob.type === 'application/json' && window.YuejiBridge
         && typeof YuejiBridge.saveBackup === 'function'){
        var fr = new FileReader();
        fr.onload = function(){
          try{ YuejiBridge.saveBackup(String(fr.result)); }catch(e){}
        };
        fr.readAsText(blob);
      }
    }catch(e){}
    return u;
  };
})();
