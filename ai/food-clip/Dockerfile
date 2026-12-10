# 메뉴 사진 인식(SigLIP 다국어 제로샷). gosua/food-ai:1.3.4 를 바꿔 끼우는 용도라 포트·주소·응답 형식이 같다.
FROM python:3.15-slim AS model
WORKDIR /w
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY data/meta.json tools/fetch_model.py ./
# 리비전을 고정해 받는다. 이미지 쪽 가중치(약 370MB)만 남긴다.
# safetensors 0.8 은 파일을 0600 으로 만든다. 실행 사용자(app)가 읽을 수 있게 권한을 연다.
RUN python fetch_model.py meta.json /models/vision && chmod -R a+rX /models && rm -rf /root/.cache/huggingface

FROM python:3.15-slim
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 HF_HUB_OFFLINE=1 HF_HOME=/tmp/hf FOOD_CLIP_MODEL=/models/vision
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt && useradd -r -u 10001 app
COPY --from=model /models /models
COPY app.py fooddecide.py multifood.py NOTICE LICENSE-MODEL-APACHE-2.0.txt ./
COPY data ./data
USER app
EXPOSE 8000
HEALTHCHECK --interval=60s --timeout=5s --start-period=120s --retries=3 \
  CMD python -c "import urllib.request,sys; sys.exit(0 if urllib.request.urlopen('http://127.0.0.1:8000/healthz', timeout=5).getcode()==200 else 1)"
CMD ["uvicorn", "app:app", "--host", "0.0.0.0", "--port", "8000", "--workers", "1"]
