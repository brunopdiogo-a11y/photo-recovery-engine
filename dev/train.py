"""Reproduz os pesos do estimador local. Apenas padrões sintéticos, sem retratos.
Python 3.12, numpy, scipy, scikit-learn 1.8. Execute com OPENBLAS_NUM_THREADS=1.
"""
import numpy as np, json
from scipy.ndimage import uniform_filter as box, gaussian_filter as blur
from sklearn.neural_network import MLPRegressor
rng=np.random.default_rng(401)
n=96
y,x=np.mgrid[:n,:n]
def features(d):
    fine=box(d,3)
    mid=box(box(d,5),5)
    wide=box(box(d,11),11)
    def grad(a,k):
        return np.hypot(np.roll(a,k,0)-np.roll(a,-k,0),np.roll(a,k,1)-np.roll(a,-k,1))
    return np.stack([d-fine,fine-mid,mid-wide,grad(fine,1),grad(fine,3),
                     grad(mid,3),box(abs(d-fine),5),box(abs(fine-mid),5)],-1)
def sample():
    a=rng.uniform(-.35,.35)*((x+y)/n-1)+.5
    for _ in range(rng.integers(4,24)):
        th=rng.random()*np.pi
        z=(x-rng.random()*n)*np.cos(th)+(y-rng.random()*n)*np.sin(th)
        k=rng.integers(4)
        if k==0: b=np.exp(-.5*(z/rng.uniform(.5,3))**2)
        elif k==1: b=np.hypot(x-rng.random()*n,y-rng.random()*n)<rng.uniform(3,35)
        elif k==2: b=abs(z)<rng.uniform(1,10)
        else: b=z>0
        a+=rng.uniform(-.30,.30)*b
    a+=rng.uniform(0,.08)*blur(rng.normal(size=a.shape),rng.uniform(.3,1.6))
    a=blur(np.clip(a,0,1),rng.uniform(.42,.82))
    d=blur(a,rng.uniform(.15,1.85))
    d=np.round(np.clip(d+rng.uniform(0,.013)*rng.normal(size=a.shape),0,1)*255)/255
    sel=tuple(rng.integers(10,n-10,(2,700)))
    return features(d)[sel],(a-d)[sel]
def data(count):
    X,Y=map(np.concatenate,zip(*(sample() for _ in range(count))))
    return X*10,Y*10
X,Y=data(560)
net=MLPRegressor(hidden_layer_sizes=(16,),batch_size=512,random_state=401,
                 max_iter=100,learning_rate_init=.003,tol=1e-6,early_stopping=True)
net.fit(X,Y)
T,U=data(45)
print('RMSE sintético em níveis de cinza (antes / predição sem limitador):',
      np.std(U)*25.5,np.sqrt(np.mean((U-net.predict(T))**2))*25.5)
print(json.dumps([v.round(8).tolist() for v in [net.coefs_[0],net.intercepts_[0],net.coefs_[1].ravel(),net.intercepts_[1][0]]],separators=(',',':')))
